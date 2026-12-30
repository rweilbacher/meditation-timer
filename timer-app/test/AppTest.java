package app.bowl.timer;
import android.app.*;import android.media.AudioManager;import android.content.*;import android.net.Uri;import android.webkit.*;import java.io.*;import java.util.*;import org.json.*;import org.junit.*;import org.junit.runner.RunWith;import org.robolectric.*;import org.robolectric.android.controller.*;import org.robolectric.annotation.*;import org.robolectric.shadows.*;import org.robolectric.util.ReflectionHelpers;import static org.junit.Assert.*;import static org.robolectric.Shadows.shadowOf;
@RunWith(RobolectricTestRunner.class) @LooperMode(LooperMode.Mode.PAUSED)
public class AppTest{
 Context c;static String SPEC="{\"start\":1000,\"T\":1,\"rounds\":0,\"bellId\":\"om\",\"bell\":\"om\",\"next\":\"heart\",\"wait\":3,\"title\":\"Bell every minute\"}";
 @Before public void up(){c=RuntimeEnvironment.getApplication();}
 void idle(){ShadowLooper.idleMainLooper();}
 ServiceController<Player> svc(){Intent i=shadowOf((Application)c).getNextStartedService();assertNotNull("service asked for",i);return Robolectric.buildService(Player.class,i).create();}
 @Test public void sitPauseResumeFinish()throws Exception{
  assertTrue(Player.begin(c,SPEC));assertFalse("only one sit",Player.begin(c,SPEC));
  ServiceController<Player> s=svc();s.startCommand(0,1);Notification n=shadowOf(s.get()).getLastForegroundNotification();assertNotNull(n);System.out.println("notification: "+n.extras.getString("android.title")+" / "+n.extras.getString("android.text")+" actions "+n.actions.length);
  assertTrue(((android.os.PowerManager.WakeLock)get(s.get(),"wake")).isHeld());
  Thread.sleep(400);
  Player.ask(c,Player.PAUSE);s.withIntent(shadowOf((Application)c).getNextStartedService()).startCommand(0,2);assertTrue(new JSONObject(Player.state()).getBoolean("isPaused"));assertFalse(((android.os.PowerManager.WakeLock)get(s.get(),"wake")).isHeld());
  Thread.sleep(120);Player.ask(c,Player.RESUME);s.withIntent(shadowOf((Application)c).getNextStartedService()).startCommand(0,3);JSONObject o=new JSONObject(Player.state());assertFalse(o.getBoolean("isPaused"));assertEquals(1,o.getInt("pauses"));assertTrue(o.getLong("pausedMs")>=100);
  Thread.sleep(200);System.out.println("state "+Player.state());
  Player.end(c);assertEquals("",Player.state());assertNotNull(shadowOf((Application)c).getNextStoppedService());s.destroy();Thread.sleep(150);
  assertEquals(1,new JSONArray(Store.done(c)).length());assertEquals("",Store.read(c,"active"));Store.clearDone(c);assertEquals("",Store.done(c));}
 @Test public void finishBeforeServiceIsUp()throws Exception{
  assertTrue(Player.begin(c,SPEC));Player.end(c);assertNull("must not stop a service that has not shown its notification",shadowOf((Application)c).getNextStoppedService());
  ServiceController<Player> s=svc();s.startCommand(0,1);assertNotNull(get(s.get(),"session"));assertTrue(shadowOf(s.get()).isStoppedBySelf());s.destroy();Store.clearDone(c);}
 @Test public void callPausesAndGoesOn()throws Exception{
  forget();AudioManager am=c.getSystemService(AudioManager.class);am.setMode(0);Player.begin(c,SPEC.replace("\"T\":1","\"T\":10").replace("1000",""+System.currentTimeMillis()));ServiceController<Player> s=svc();s.startCommand(0,1);
  assertNull("must not take the sound from others",shadowOf(am).getLastAudioFocusRequest());
  secs(2);assertFalse(paused());am.setMode(AudioManager.MODE_RINGTONE);secs(2);assertTrue("rings: pause",paused());assertTrue("awake to notice the end",held(s));am.setMode(AudioManager.MODE_IN_CALL);secs(3);assertTrue(paused());am.setMode(0);secs(2);assertFalse("call over: go on",paused());
  am.setMode(AudioManager.MODE_IN_CALL);secs(2);assertTrue(paused());s.withIntent(new Intent(c,Player.class).setAction(Player.RESUME)).startCommand(0,2);secs(3);assertFalse("resumed by hand during the call: leave it",paused());am.setMode(0);secs(2);assertFalse(paused());
  s.withIntent(new Intent(c,Player.class).setAction(Player.PAUSE)).startCommand(0,3);assertFalse(held(s));am.setMode(AudioManager.MODE_IN_CALL);secs(2);am.setMode(0);secs(3);assertTrue("paused by hand: a call must not resume it",paused());
  assertNull(shadowOf(am).getLastAudioFocusRequest());Player.end(c);s.destroy();Store.clearDone(c);}
 @Test public void killedDuringACall()throws Exception{
  forget();AudioManager am=c.getSystemService(AudioManager.class);am.setMode(AudioManager.MODE_IN_CALL);Store.write(c,"active",new JSONObject(SPEC).put("T",10).put("pos",303).put("isPaused",true).put("call",true).put("pauses",1).put("pausedMs",0).put("pausedAt",System.currentTimeMillis()-900000).put("savedAt",System.currentTimeMillis()-900000).put("boot",0).toString());
  ServiceController<Player> s=Robolectric.buildService(Player.class).create();s.get().onStartCommand(null,0,1);assertTrue(paused());assertTrue(held(s));secs(3);assertTrue(paused());am.setMode(0);secs(2);assertFalse(paused());assertEquals(303,new JSONObject(Player.state()).getDouble("pos"),400);assertNull(shadowOf(am).getLastAudioFocusRequest());Player.end(c);s.destroy();Store.clearDone(c);}
 static boolean paused()throws Exception{return new JSONObject(Player.state()).getBoolean("isPaused");}
 static boolean held(ServiceController<Player> s)throws Exception{return((android.os.PowerManager.WakeLock)get(s.get(),"wake")).isHeld();}
 static void secs(int n){ShadowLooper.idleMainLooper(n,java.util.concurrent.TimeUnit.SECONDS);}
 @Test public void rescueAfterCrash()throws Exception{Store.write(c,"active",SPEC);Store.rescue(c);JSONArray a=new JSONArray(Store.done(c));assertEquals(1,a.length());assertTrue(a.getJSONObject(0).getBoolean("cut"));Store.rescue(c);assertEquals(1,new JSONArray(Store.done(c)).length());Store.clearDone(c);}
 static void forget()throws Exception{java.lang.reflect.Field f=Player.class.getDeclaredField("sit");f.setAccessible(true);f.set(null,null);}  // what a killed process leaves: nothing but the files
 AlarmManager am(){return c.getSystemService(AlarmManager.class);}
 java.util.List<ShadowAlarmManager.ScheduledAlarm> alarms(){return shadowOf(am()).getScheduledAlarms();}
 /** Saves a running sit as it was secondsAgo at position pos, then "kills" the app and lets the restarted service take over. */
 double[] killed(int T,int rounds,double pos,int secondsAgo,boolean paused,String action)throws Exception{
  forget();JSONObject o=new JSONObject(SPEC).put("T",T).put("rounds",rounds).put("start",System.currentTimeMillis()-(long)((pos+secondsAgo)*1000)).put("pos",pos).put("isPaused",paused).put("pauses",paused?1:0).put("pausedMs",0).put("pausedAt",paused?System.currentTimeMillis():0).put("savedAt",System.currentTimeMillis()-secondsAgo*1000L).put("boot",0);
  Store.write(c,"active",o.toString());final ByteArrayOutputStream heard=new ByteArrayOutputStream();final ShadowAudioTrack.OnAudioDataWrittenListener l=(t,d,f)->{synchronized(heard){if(heard.size()<96000*400)heard.write(d,0,d.length);}};ShadowAudioTrack.addAudioDataListener(l);
  ServiceController<Player> s=Robolectric.buildService(Player.class,action==null?null:new Intent(c,Player.class).setAction(action)).create();
  int r=s.get().onStartCommand(action==null?null:new Intent(c,Player.class).setAction(action),0,1);if(Player.state().isEmpty()){s.destroy();return new double[]{-1,r};}
  double at=new JSONObject(Player.state()).getDouble("pos");double first=-1;int i=0;
  // listens until the bell comes, however slow the machine is. While paused, half a second of nothing is enough.
  for(long end=System.currentTimeMillis()+(paused?500:20000);first<0&&System.currentTimeMillis()<end;){Thread.sleep(50);byte[] b;synchronized(heard){b=heard.toByteArray();}for(;first<0&&i<b.length/4;i++)if(Math.abs((short)(b[4*i]&255|b[4*i+1]<<8))>2500)first=i/24000.;}
  int stops=new JSONObject(Player.state().isEmpty()?new JSONArray(Store.done(c)).getJSONObject(0).toString():Player.state()).getInt("stops");int na=alarms().size();Player.end(c);int left=alarms().size();s.destroy();ShadowAudioTrack.removeAudioDataListener(l);Thread.sleep(100);Store.clearDone(c);return new double[]{at,r,first,stops,na,left};}
 @Test public void killedBetweenBells()throws Exception{double[] r=killed(10,0,303,40,false,null);System.out.println("killed at 5:00, back 40 s later: position "+r[0]+", next bell after "+r[2]+" s, alarms "+r[4]+" then "+r[5]);assertEquals(343,r[0],1);assertEquals(260,r[2],1);assertEquals(Service.START_STICKY,(int)r[1]);assertEquals(1,(int)r[3]);assertEquals(0,(int)r[5]);}
 @Test public void killedOverABell()throws Exception{double[] r=killed(10,0,598,12,false,"watch");System.out.println("killed 5 s before a bell, back 12 s later: rings after "+r[2]+" s");assertEquals(.5,r[2],.1);}
 @Test public void bellHeardThenKilledDoesNotRingTwice()throws Exception{double[] r=killed(5,0,303.2,22,false,"watch");System.out.println("killed just after a bell: next after "+r[2]+" s");assertEquals(278,r[2],1);}
 @Test public void killedWhilePaused()throws Exception{double[] r=killed(10,0,303,40,true,null);assertEquals(303,r[0],.1);assertEquals(-1,r[2],0);}
 @Test public void goneTooLongIsFiled()throws Exception{double[] r=killed(5,0,303,900,false,null);assertEquals(-1,r[0],0);Player.wakeUp(c);JSONArray a=new JSONArray(Store.done(c));assertEquals(1,a.length());assertTrue(a.getJSONObject(0).getBoolean("cut"));Store.clearDone(c);}
 @Test public void killedNearTheEndStillFinishes()throws Exception{double[] r=killed(5,2,601,20,false,"watch");System.out.println("killed 2 s before the final bell, back 20 s later: rings after "+r[2]+" s");assertEquals(.5,r[2],.1);}
 @Test public void alarmsFollowTheBells()throws Exception{
  forget();Player.begin(c,SPEC.replace("\"T\":1","\"T\":10").replace("1000",""+System.currentTimeMillis()));ServiceController<Player> s=svc();s.startCommand(0,1);Player.Sit x=(Player.Sit)sit();x.started=true;x.paused=true;Thread.sleep(150);x.pos=103;x.paused=false;Player.arm(c,x);long now=System.currentTimeMillis();StringBuilder b=new StringBuilder();for(ShadowAlarmManager.ScheduledAlarm a:alarms()){b.append(Math.round((a.getTriggerAtMs()-now)/1000.)+"s"+(a.getAlarmClockInfo()!=null?" clock ":" "));}System.out.println("100 s into 10 min: alarms in "+b);assertEquals(2,alarms().size());
  s.withIntent(new Intent(c,Player.class).setAction(Player.PAUSE)).startCommand(0,2);assertEquals(0,alarms().size());s.withIntent(new Intent(c,Player.class).setAction(Player.RESUME)).startCommand(0,3);assertTrue(alarms().size()>0);Player.end(c);assertEquals(0,alarms().size());s.destroy();Store.clearDone(c);}
 static Object sit()throws Exception{java.lang.reflect.Field f=Player.class.getDeclaredField("sit");f.setAccessible(true);return f.get(null);}
 static Thread sound()throws Exception{for(Thread t:Thread.getAllStackTraces().keySet())if(t.getName().equals("sit")&&t.isAlive())return t;return null;}
 @Test public void pausedOrIdleCostsNothing()throws Exception{
  forget();Player.begin(c,SPEC.replace("\"T\":1","\"T\":10").replace("1000",""+System.currentTimeMillis()));ServiceController<Player> s=svc();s.startCommand(0,1);Thread.sleep(300);s.withIntent(new Intent(c,Player.class).setAction(Player.PAUSE)).startCommand(0,2);Thread.sleep(300);
  double p=new JSONObject(Player.state()).getDouble("pos");assertNull("no audio track while paused",get(s.get(),"track"));Thread t=sound();assertEquals(Thread.State.WAITING,t.getState());assertEquals(0,alarms().size());assertFalse(((android.os.PowerManager.WakeLock)get(s.get(),"wake")).isHeld());File f=new File(c.getFilesDir(),"active.json");long m=f.lastModified();Thread.sleep(1200);assertEquals(m,f.lastModified());assertEquals(p,new JSONObject(Player.state()).getDouble("pos"),0);
  s.withIntent(new Intent(c,Player.class).setAction(Player.RESUME)).startCommand(0,3);Thread.sleep(300);assertNotNull(get(s.get(),"track"));double q=new JSONObject(Player.state()).getDouble("pos");assertTrue(p+" "+q,q>=p);System.out.println("paused at "+p+", went on from there: "+(q>=p));
  Player.end(c);s.destroy();Thread.sleep(200);assertNull("no thread after a sit",sound());assertEquals(0,alarms().size());assertFalse(((android.os.PowerManager.WakeLock)get(s.get(),"wake")).isHeld());assertNotNull(shadowOf((Application)c).getNextStoppedService());Store.clearDone(c);}
 /** Taps the button with a pretend GitHub that has the given version. Returns what the page was told last. */
 String tapUpdate(MainActivity a,int code,byte[] apk,int size)throws Exception{
  com.sun.net.httpserver.HttpServer h=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);final java.util.List<String> asked=Collections.synchronizedList(new ArrayList<>());
  h.createContext("/",x->{String p=x.getRequestURI().getPath();asked.add(p);byte[] r=code>0&&p.equals("/latest/download/update.json")?("{\"code\":"+code+",\"name\":\"9.9\",\"size\":"+size+"}").getBytes():p.equals("/download/v9.9/timer-9.9.apk")?apk:null;x.sendResponseHeaders(r==null?404:200,r==null?-1:r.length);if(r!=null)x.getResponseBody().write(r);x.close();});h.start();
  Updater.releases="http://127.0.0.1:"+h.getAddress().getPort()+"/";WebView w=(WebView)get(a,"web");
  idle();w.evaluateJavascript("",null);   // forget what the last tap ended with
  try{((MainActivity.Bridge)shadowOf(w).getJavascriptInterface("Native")).update();idle();String js="";for(int i=0;i<100;i++){Thread.sleep(50);idle();js=""+shadowOf(w).getLastEvaluatedJavascript();if(js.contains("nativeUpdate")&&js.endsWith(",false)"))break;}System.out.println("update: "+asked+" -> "+js);return js;}finally{h.stop(0);}}
 static Intent result(int id,int status){return new Intent().putExtra(android.content.pm.PackageInstaller.EXTRA_SESSION_ID,id).putExtra(android.content.pm.PackageInstaller.EXTRA_STATUS,status);}
 @Test public void updateNow()throws Exception{
  ActivityController<MainActivity> ac=Robolectric.buildActivity(MainActivity.class).setup();MainActivity a=ac.get();WebView w=(WebView)get(a,"web");MainActivity.Bridge b=(MainActivity.Bridge)shadowOf(w).getJavascriptInterface("Native");idle();while(shadowOf(a).getNextStartedActivity()!=null);
  android.content.pm.PackageInstaller all=c.getPackageManager().getPackageInstaller();assertEquals(Updater.installed(c).versionName,b.version());
  // not allowed to install yet: ask, download nothing
  shadowOf(c.getPackageManager()).setCanRequestPackageInstalls(false);b.update();idle();assertEquals("android.settings.MANAGE_UNKNOWN_APP_SOURCES",shadowOf(a).getNextStartedActivity().getAction());assertEquals(0,all.getMySessions().size());
  shadowOf(c.getPackageManager()).setCanRequestPackageInstalls(true);byte[] apk=new byte[300000];new Random(1).nextBytes(apk);int mine=(int)Updater.installed(c).getLongVersionCode();
  assertTrue(tapUpdate(a,0,apk,1).contains("No update has been published"));
  assertTrue(tapUpdate(a,mine,apk,apk.length).contains("newest version"));assertEquals(0,all.getMySessions().size());
  assertTrue("cut off",tapUpdate(a,mine+1,apk,apk.length+5).contains("could not be downloaded"));assertEquals(0,all.getMySessions().size());
  // a sit that runs is never cut off by an update
  forget();Player.begin(c,SPEC);assertTrue(tapUpdate(a,mine+1,apk,apk.length).contains("Finish your sit"));assertEquals(0,all.getMySessions().size());Player.end(c);svc().startCommand(0,1).destroy();Store.clearDone(c);
  assertTrue(tapUpdate(a,mine+1,apk,apk.length).contains("Installing version 9.9"));java.lang.reflect.Field f=Updater.class.getDeclaredField("current");f.setAccessible(true);int id=f.getInt(null);assertTrue(id>=0);
  // Android's question: shown at once if the screen is in front, otherwise when it comes back. One for an earlier attempt is ignored.
  Updater u=new Updater();Intent q=new Intent("question");idle();while(shadowOf(a).getNextStartedActivity()!=null);
  u.onReceive(c,result(id+1,-1).putExtra(Intent.EXTRA_INTENT,q));assertNull(shadowOf(a).getNextStartedActivity());
  u.onReceive(c,result(id,-1).putExtra(Intent.EXTRA_INTENT,q));assertEquals("question",shadowOf(a).getNextStartedActivity().getAction());
  ac.pause().stop();u.onReceive(c,result(id,-1).putExtra(Intent.EXTRA_INTENT,q));assertNull(shadowOf(a).getNextStartedActivity());ac.restart().start().resume();assertEquals("question",shadowOf(a).getNextStartedActivity().getAction());
  u.onReceive(c,result(id,android.content.pm.PackageInstaller.STATUS_FAILURE_ABORTED));idle();assertTrue(shadowOf(w).getLastEvaluatedJavascript().contains("was not installed"));ac.pause().stop().destroy();}
 @Test public void screenMemoryTaken()throws Exception{ActivityController<MainActivity> ac=Robolectric.buildActivity(MainActivity.class).setup();MainActivity a=ac.get();WebView w=(WebView)get(a,"web");ac.pause().stop();assertTrue(shadowOf(w).getWebViewClient().onRenderProcessGone(w,null));assertTrue(a.isFinishing());ac.destroy();}
 @Test public void screenAndFiles()throws Exception{
  ActivityController<MainActivity> ac=Robolectric.buildActivity(MainActivity.class).setup();MainActivity a=ac.get();WebView w=(WebView)get(a,"web");assertEquals("file:///android_asset/index.html",shadowOf(w).getLastLoadedUrl());
  MainActivity.Bridge b=(MainActivity.Bridge)shadowOf(w).getJavascriptInterface("Native");assertEquals("",b.load("sits"));b.save("sits","{\"s-1\":{\"start\":1,\"dur\":60,\"T\":5,\"n\":1}}");b.save("nope","x");assertEquals("",b.load("nope"));b.save("prefs","{\"T\":7}");assertEquals("{\"T\":7}",b.load("prefs"));
  File f=File.createTempFile("own",".json");Uri u=Uri.parse("content://com.google.android.apps.docs.storage/x");final ByteArrayOutputStream[] got={null};
  ShadowContentResolver cr=shadowOf(c.getContentResolver());cr.registerOutputStreamSupplier(u,()->got[0]=new ByteArrayOutputStream());
  idle();Intent q=shadowOf(a).getNextStartedActivity();assertEquals("android.settings.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",q.getAction());System.out.println("asks "+q);assertFalse(new JSONObject(b.access()).getBoolean("battery"));assertTrue(new JSONObject(b.access()).getBoolean("background"));shadowOf(c.getSystemService(android.os.PowerManager.class)).setIgnoringBatteryOptimizations(c.getPackageName(),true);assertTrue(new JSONObject(b.access()).getBoolean("battery"));b.appInfo();idle();assertEquals("android.settings.APPLICATION_DETAILS_SETTINGS",shadowOf(a).getNextStartedActivity().getAction());b.exportFile("a.json");idle();Intent p=shadowOf(a).getNextStartedActivity();assertEquals(Intent.ACTION_CREATE_DOCUMENT,p.getAction());assertEquals("a.json",p.getStringExtra(Intent.EXTRA_TITLE));
  ac.get().onActivityResult(1,-1,new Intent().setData(u));shadowOf(((android.os.Handler)get(a,"files")).getLooper()).idle();idle();assertEquals("meditation-timer",new JSONObject(got[0].toString()).getString("app"));assertEquals(1,new JSONObject(got[0].toString()).getJSONObject("sits").length());System.out.println("page told: "+shadowOf(w).getLastEvaluatedJavascript());
  cr.registerInputStream(u,new ByteArrayInputStream("{\"q\":\"it's\"}".getBytes()));a.onActivityResult(2,-1,new Intent().setData(u));shadowOf(((android.os.Handler)get(a,"files")).getLooper()).idle();idle();System.out.println("page told: "+shadowOf(w).getLastEvaluatedJavascript());
  a.onActivityResult(3,-1,new Intent().setData(u));shadowOf(((android.os.Handler)get(a,"files")).getLooper()).idle();idle();got[0]=null;Store.backup(c);System.out.println("backup "+b.backupState());assertTrue(new JSONObject(b.backupState()).getBoolean("docsOk"));Store.backup(c);assertTrue(new JSONObject(b.backupState()).getBoolean("docsOk"));assertEquals("Google Drive",new JSONObject(b.backupState()).getString("ownName"));
  a.onBackPressed();b.awake(true);idle();assertTrue((a.getWindow().getAttributes().flags&128)!=0);b.preview("om",0);b.preview("heart",5);for(int i=0;i<60&&get(a,"preview")==null;i++)Thread.sleep(50);assertNotNull(get(a,"preview"));b.preview("om",0);b.preview("",0);Thread.sleep(700);b.preview("",0);Thread.sleep(200);assertNull(get(a,"preview"));b.preview("../x",0);idle();ac.pause().stop().destroy();}
 int ring=0;
 static double lead(long lateMs){return Math.min(3,3.6-Math.min(2,lateMs/1000.));}
 void whole(int slowMs)throws Exception{whole(slowMs,"om","heart",154.0);}
 void whole(int slowMs,String one,String two,double ends)throws Exception{
  final long[] wrote={0,0};    // when the first sound was written, and the first after the 0.6 s that go out before the lead-in is shortened
  final ByteArrayOutputStream heard=new ByteArrayOutputStream();ShadowAudioTrack.OnAudioDataWrittenListener l=(t,d,f)->{synchronized(heard){long now=System.currentTimeMillis();if(wrote[0]==0)wrote[0]=now;if(wrote[1]==0&&heard.size()>=57600)wrote[1]=now;heard.write(d,0,d.length);}};ShadowAudioTrack.addAudioDataListener(l);
  long tap=System.currentTimeMillis()-slowMs;assertTrue(Player.begin(c,SPEC.replace("\"rounds\":0","\"rounds\":2").replace("\"bell\":\"om\",\"next\":\"heart\"","\"bell\":\""+one+"\",\"next\":\""+two+"\"").replace("\"wait\":3","\"wait\":3,\"ring\":"+ring).replace("1000",""+tap)));ServiceController<Player> s=svc();s.startCommand(0,1);long t0=System.currentTimeMillis();while(!Player.state().isEmpty()&&System.currentTimeMillis()-t0<20000){Thread.sleep(50);idle();}
  assertEquals("",Player.state());JSONObject o=new JSONArray(Store.done(c)).getJSONObject(0);byte[] b=heard.toByteArray();short[][] bells={Score.shorten(Player.bell(c,one),ring),Score.shorten(Player.bell(c,two),ring)};StringBuilder x=new StringBuilder();java.util.List<Integer> at=new ArrayList<>();
  // exact strike: the first place where the bell minus the 31-high tone fits
  int n=b.length/4;short[] y=new short[n];for(int i=0;i<n;i++)y[i]=(short)(b[4*i]&255|b[4*i+1]<<8);
  for(int i=0;i<n;i++)if(Math.abs(y[i])>2500){int best=0,wh=0;double be=1e18;for(int w=0;w<2;w++)for(int g=Math.max(0,i-2400);g<=i;g++){double e=0;for(int k=0;k<3000;k++)e+=Math.abs(y[g+k]-bells[w][2*k]);if(e<be){be=e;best=g;wh=w;}}at.add(best);x.append(wh==0?"root ":"om ");i=best+24000*30;}
  System.out.println("started "+slowMs+" ms late: bells "+x+"at "+at.get(0)/24000.+" s of sound, gaps "+(at.get(1)-at.get(0))/24000.+" "+(at.get(2)-at.get(1))/24000.+", ended at "+o.getDouble("pos"));
  // both sides, every sample of the whole sit: the bell of that round plus the quiet tone, give or take rounding
  int g0=at.get(0),wrong=0;for(int i=0;i<n;i++){int r=(i-g0)/1440000,o2=(i-g0)%1440000;short[] z=bells[r==1?1:0];for(int h=0;h<2;h++){int v=(short)(b[4*i+2*h]&255|b[4*i+2*h+1]<<8),w=i>=g0&&r<3&&2*o2<z.length?z[2*o2+h]:0;if(Math.abs(v-w)>32)wrong++;}}System.out.println("started: "+one+"/"+two+", samples off "+wrong+" of "+2*n);assertEquals(0,wrong);
  assertEquals("root om root ",x.toString());
  // The lead-in is shorter by as much as the sound was late, 2 s at most. How late depends on the machine too, so that is measured.
  double first=at.get(0)/24000.,from=lead(wrote[1]-tap),to=lead(wrote[0]-tap);assertTrue(from+" <= "+first+" <= "+to,first>=from-.02&&first<=to+.02);assertEquals(60*24000,at.get(1)-at.get(0),1);assertEquals(ends,o.getDouble("pos"),.15);assertNotNull(shadowOf((Application)c).getNextStoppedService());s.destroy();Store.clearDone(c);}
 @Test public void removedBellIsNotSilent()throws Exception{assertArrayEquals(Player.bell(c,"om"),Player.bell(c,"om-still"));assertArrayEquals(Player.bell(c,"heart"),Player.bell(c,"heart-p"));assertArrayEquals(Player.bell(c,"high-om"),Player.bell(c,"high-om-stereo"));
  String was=SPEC;SPEC=SPEC.replace("\"bell\":\"om\"","\"bell\":\"root-c\"");try{double[] r=killed(10,0,598,12,false,"watch");assertEquals(.5,r[2],.1);}finally{SPEC=was;}}
 @Test public void everyBellPlays()throws Exception{String[] l=c.getAssets().list("bells");System.out.println("started: "+l.length+" bells in the app");short[][] b=new short[l.length][];for(int k=0;k<l.length;k++){b[k]=Player.bell(c,l[k].replace(".flac",""));assertTrue(l[k],b[k].length>2*24000*5&&b[k].length<2*24000*45);
   Score s=new Score(3,1,1,b[k],b[k]);short[] o=new short[9600];double diff=0;for(long at=0;at<s.end();at+=4800){s.fill(at,o,4800);for(int i=0;i<4800;i++)diff+=Math.abs(o[2*i]-o[2*i+1]);}assertTrue(l[k]+" is stereo",diff/s.end()>1);}}
 @Test public void shortBellsInASit()throws Exception{ring=5;whole(0,"om","heart",134.13);whole(1200,"dusk","tingsha",134.13);
  String was=SPEC;SPEC=SPEC.replace("\"wait\":3","\"wait\":3,\"ring\":5");try{double[] r=killed(1,0,62,43,false,"watch");System.out.println("killed: short bell 42 s late rings after "+r[2]);assertEquals(.5,r[2],.1);}finally{SPEC=was;}}
 static double level(short[] s,int from,int to){double e=1;for(int i=2*from;i<2*to;i++)e+=(double)s[i]*s[i];return 10*Math.log10(e/(to-from));}
 @Test public void shortBellsFadeOut()throws Exception{for(String f:c.getAssets().list("bells")){String n=f.replace(".flac","");short[] b=Player.bell(c,n);assertSame(b,Score.shorten(b,0));int before=0;
   for(int sec=3;sec<20;sec++){short[] s=Score.shorten(b,sec);int len=s.length/2,from=n.equals("rubbed")?139200:n.equals("two-bowls")||n.equals("heart-soft")?18000:0;assertTrue(len>=before&&len<=b.length/2);before=len;
     double top=level(s,from+2400,from+24000),last=level(s,len-(len-from)/5-4800,len-(len-from)/5);assertTrue(n+" "+sec+" is already faint before the last taper: "+(last-top),last-top<-42);int tail=0;for(int i=2*(len-240);i<2*len;i++)tail=Math.max(tail,Math.abs(s[i]));assertTrue(n+" "+sec+" tail "+tail,tail<=2);}}}
 @Test public void bellsUnpackExactly()throws Exception{File[] l=new File(System.getProperty("app.dir"),"bells").listFiles((d,n)->n.endsWith(".pcm"));assertTrue(l.length>=4);long t0=System.nanoTime();for(File f:l){String n=f.getName().replace(".pcm","");byte[] p=java.nio.file.Files.readAllBytes(f.toPath());short[] s=Player.bell(c,n);assertEquals(n,p.length/2,s.length);for(int i=0;i<s.length;i++){int k=i*2;if(s[i]!=(short)(p[k]&255|p[k+1]<<8))fail(n+" "+i);}}System.out.println("started: "+l.length+" bells unpack exactly");
  InputStream in=c.getAssets().open("bells/om.flac");byte[] z=new byte[in.available()];for(int g=0;g<z.length;)g+=in.read(z,g,z.length-g);for(int q=42;q<z.length;q+=997){byte[] y=z.clone();y[q]^=4;try{Flac.stereo(y);fail("damage at "+q+" unnoticed");}catch(IOException e){}}}
 @Test public void lateLongBellFits()throws Exception{String was=SPEC;SPEC=SPEC;try{double[] r=killed(1,0,62,27,false,"watch");System.out.println("killed: long bell 26 s late rings after "+r[2]);assertEquals(.5,r[2],.1);r=killed(1,0,62,43,false,"watch");System.out.println("killed: 42 s late waits for the next, after "+r[2]);assertEquals(18,r[2],.3);}finally{SPEC=was;}}
 @Test public void promptStart()throws Exception{whole(0);}
 @Test public void slowStart()throws Exception{whole(1200);}
 @Test public void verySlowStart()throws Exception{whole(4000);}
 @Test public void countdownRunsFromTheTap()throws Exception{assertTrue(Player.begin(c,SPEC.replace("1000",""+(System.currentTimeMillis()-700))));double p=new JSONObject(Player.state()).getDouble("pos");assertTrue(""+p,p>=.7&&p<1);Player.end(c);svc().startCommand(0,1).destroy();Store.clearDone(c);}
 static Object get(Object o,String f)throws Exception{java.lang.reflect.Field x=o.getClass().getDeclaredField(f);x.setAccessible(true);return x.get(o);}
}
