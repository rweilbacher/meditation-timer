const {chromium}=require('playwright');
const G='#4c7670',P='#eef3f0',H='#d9ab6c';
const O={
 Now:`<path fill="${P}" d="M0,0h108v108h-108z"/><path fill="none" stroke="#cbded7" stroke-width="3" d="M54,27a27,27 0 1,1 -0.01,0z"/><path fill="none" stroke="${H}" stroke-width="3" stroke-linecap="round" d="M54,27a27,27 0 0,1 27,27"/><circle cx="54" cy="54" r="22" fill="#6d9690"/><circle cx="54" cy="54" r="19.5" fill="${G}"/>`,
 A:`<rect width="108" height="108" fill="${G}"/><circle cx="54" cy="54" r="17" fill="${P}"/>`,
 B:`<rect width="108" height="108" fill="${G}"/><circle cx="54" cy="54" r="18.5" fill="none" stroke="${P}" stroke-width="5"/>`,
 C:`<rect width="108" height="108" fill="${G}"/><path fill="${P}" d="M33,46h42a21,21 0 0,1 -42,0z"/>`,
 D:`<rect width="108" height="108" fill="${G}"/><circle cx="54" cy="54" r="11" fill="${P}"/><circle cx="54" cy="54" r="21" fill="none" stroke="${P}" stroke-width="3"/>`};
const ic=(k,s,r)=>`<svg width="${s}" height="${s}" viewBox="18 18 72 72" style="border-radius:${r}">${O[k]}</svg>`;
const row=(bg,fg,s,r)=>`<div class="r" style="background:${bg};color:${fg}">${Object.keys(O).map(k=>`<div>${ic(k,s,r)}<p>${s>100?(k==='Now'?'Now':k):'Meditation…'}</p></div>`).join('')}</div>`;
(async()=>{const b=await chromium.launch(),p=await b.newPage({viewport:{width:760,height:600},deviceScaleFactor:2});
await p.setContent(`<style>body{margin:0;font:14px sans-serif}.r{display:grid;grid-template-columns:repeat(5,1fr);padding:22px 10px 8px;text-align:center}p{margin:7px 0 12px;font-size:13px}.r:first-child p{font-size:20px;font-weight:600}svg{display:inline-block;overflow:hidden}</style>`+row('#fff','#1d2b28',116,'50%')+row('#dfe5ea','#1d2b28',60,'50%')+row('#1b2430','#f2f5f4',60,'50%')+row('#c9b8a6','#1d2b28',60,'30%'));
await (await p.$('body')).screenshot({path:__dirname+'/icon-options.png'});await b.close()})()
