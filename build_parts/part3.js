/* =====================================================================
   RENDERING
   ===================================================================== */
function resize(){
  dpr=Math.min(2,window.devicePixelRatio||1);
  cv.width=Math.max(320,(window.innerWidth*dpr)|0);
  cv.height=Math.max(400,(window.innerHeight*dpr)|0);
  vw=cv.width;vh=cv.height;
  gradKey='';
}
function curTS(){return Math.max(2.5,(vh/85)*cam.zoom)}
function screenToWorld(sx,sy){const t=curTS();return{x:cam.x+(sx-vw/2)/t,y:cam.y+(sy-vh/2)/t}}
function zoomAt(sx,sy,factor){
  const t0=curTS(),w=screenToWorld(sx,sy);
  cam.zoom=clamp(cam.zoom*factor,0.42,3.4);
  const t1=curTS();
  cam.x=w.x-(sx-vw/2)/t1;cam.y=w.y-(sy-vh/2)/t1;clampCam();
}
function clampCam(){
  const t=curTS(),hw=vw/(2*t),hh=vh/(2*t);
  cam.x=TW<=hw*2?TW/2:clamp(cam.x,hw-4,TW-hw+4);
  cam.y=clamp(cam.y,-26+hh*0.4,TH-hh*0.55);
}
function px(wx,wy,ww,wh,col){
  const t=curTS();
  ctx.fillStyle=col;
  ctx.fillRect(Math.round((wx-cam.x)*t+vw/2),Math.round((wy-cam.y)*t+vh/2),
    Math.max(1,Math.round(ww*t)),Math.max(1,Math.round(wh*t)));
}

/* ---------- sky ---------- */
const SKY_DAY=[[92,156,206],[148,194,220],[204,222,198]];
const SKY_NIGHT=[[7,11,30],[14,20,44],[26,32,58]];
let gradCache=null,gradKey='';
function dayLight(){
  const t=timeOfDay;
  if(t<0.22||t>0.78)return 0.1;
  if(t<0.3)return lerp(0.1,1,(t-0.22)/0.08);
  if(t>0.7)return lerp(1,0.1,(t-0.7)/0.08);
  return 1;
}
function mixc(a,b,t){return[a[0]+(b[0]-a[0])*t,a[1]+(b[1]-a[1])*t,a[2]+(b[2]-a[2])*t]}
function css(c){return`rgb(${c[0]|0},${c[1]|0},${c[2]|0})`}
function drawSky(){
  const day=dayLight(),t=timeOfDay;
  let dusk=0;
  if(t>0.18&&t<0.34)dusk=1-Math.abs(t-0.26)/0.08;
  else if(t>0.66&&t<0.84)dusk=1-Math.abs(t-0.75)/0.09;
  dusk=clamp(dusk,0,1);
  const key=((day*16)|0)*1000+((dusk*8)|0)*10+((weather.intensity*4)|0)+':'+vh;
  if(key!==gradKey){
    gradKey=key;
    const g=ctx.createLinearGradient(0,0,0,vh);
    const top=mixc(SKY_NIGHT[0],SKY_DAY[0],day),mid=mixc(SKY_NIGHT[1],SKY_DAY[1],day),hor=mixc(SKY_NIGHT[2],SKY_DAY[2],day);
    const hor2=mixc(hor,[236,142,78],dusk*0.65);
    const dim=1-weather.intensity*0.45;
    g.addColorStop(0,css([top[0]*dim,top[1]*dim,top[2]*dim*1.05]));
    g.addColorStop(0.55,css(mid));
    g.addColorStop(1,css(hor2));
    gradCache=g;
  }
  ctx.fillStyle=gradCache;ctx.fillRect(0,0,vw,vh);
  // stars
  if(day<0.55){
    ctx.fillStyle='#fff';
    for(const s of STARS){
      const a=(0.55-day)/0.45*(0.4+0.6*Math.abs(Math.sin(simTime*s.tw+s.ph)));
      if(a<=0.02)continue;
      ctx.globalAlpha=a*0.9;ctx.fillRect(s.x*vw,s.y*vh*0.6,s.s,s.s);
    }
    ctx.globalAlpha=1;
  }
  // sun & moon
  const drawOrb=(frac,isSun)=>{
    if(frac<0||frac>1)return;
    const ox=vw*(0.06+0.88*frac),oy=vh*0.24-Math.sin(frac*Math.PI)*vh*0.17;
    const r=Math.max(6,vh*0.016);
    const g=ctx.createRadialGradient(ox,oy,0,ox,oy,r*4);
    g.addColorStop(0,isSun?'rgba(255,214,94,.5)':'rgba(200,214,255,.3)');
    g.addColorStop(1,'rgba(0,0,0,0)');
    ctx.fillStyle=g;ctx.fillRect(ox-r*4,oy-r*4,r*8,r*8);
    ctx.fillStyle=isSun?'#ffd75e':'#dfe4f0';
    ctx.fillRect(ox-r,oy-r*0.6,r*2,r*1.2);
    ctx.fillRect(ox-r*0.6,oy-r,r*1.2,r*2);
    if(isSun){ctx.fillStyle='#ffe9a8';ctx.fillRect(ox-r*0.4,oy-r*0.4,r*0.8,r*0.8)}
    else{ctx.fillStyle='#c3c9dc';ctx.fillRect(ox+r*0.1,oy-r*0.2,r*0.5,r*0.5)}
  };
  const tN=timeOfDay;
  if(tN>0.24&&tN<0.76)drawOrb((tN-0.24)/0.52,true);
  else{const nf=tN>0.76?(tN-0.76)/0.48:(tN+0.24)/0.48;drawOrb(nf,false)}
}
const STARS=[];for(let i=0;i<70;i++)STARS.push({x:Math.random(),y:Math.random(),s:1+Math.random()*1.6,tw:0.5+Math.random()*2,ph:Math.random()*7});
const CLOUDS=[];for(let i=0;i<7;i++)CLOUDS.push({fx:Math.random(),fy:0.05+Math.random()*0.2,s:0.5+Math.random(),spd:0.004+Math.random()*0.01});
function drawClouds(dt){
  const day=dayLight(),it=weather.intensity;
  for(const c of CLOUDS){
    c.fx-=c.spd*dt*(1+it*1.6);if(c.fx<-0.15)c.fx+=1.3;
    const x=c.fx*(vw+260)-130,y=c.fy*vh*0.5+vh*0.03,s=c.s*vh*0.028;
    let r=235,g=240,b=245;
    if(it>0.05){r=lerp(r,120,it);g=lerp(g,130,it);b=lerp(b,150,it)}
    const nl=Math.min(0.85,0.55+0.5*day);r*=nl;g*=nl;b*=nl;
    ctx.fillStyle=`rgba(${r|0},${g|0},${b|0},${Math.min(0.62,0.4+it*0.22)})`;
    ctx.beginPath();
    ctx.arc(x+s*0.8,y,s*0.62,0,7);
    ctx.arc(x+s*1.5,y-s*0.28,s*0.5,0,7);
    ctx.arc(x+s*2.1,y+s*0.05,s*0.44,0,7);
    ctx.arc(x+s*1.2,y+s*0.3,s*0.55,0,7);
    ctx.fill();
  }
}
function drawHills(){
  const horY=(SURF+2.5-cam.y)*curTS()+vh/2;
  if(horY<-80||horY>vh+120)return;
  const day=dayLight();
  for(let k=0;k<2;k++){
    const par=k?0.5:0.28,A=k?vh*0.02:vh*0.035,B=vh*0.012;
    const base=k?0.9:0.75;
    const c1=mixc([22,30,24],k?[47,74,46]:[62,90,58],day);
    ctx.fillStyle=`rgba(${c1[0]|0},${c1[1]|0},${c1[2]|0},${base})`;
    for(let sx=-6;sx<vw+6;sx+=6){
      const wx=(sx-vw/2)/curTS()+cam.x*par;
      const h=A*Math.sin(wx*0.05+k*9)+B*Math.sin(wx*0.13+k*3)+A*0.8;
      ctx.fillRect(sx,horY-h,6,h+70);
    }
  }
}

/* ---------- decor baking ---------- */
function dpx(tx,ty,w,h,col){decorCtx.fillStyle=col;decorCtx.fillRect(tx*TPU,ty*TPU,w*TPU,h*TPU)}
function clearDecor(d){
  let x0=d.x-6,y0=d.y-14,x1=d.x+6,y1=d.y+3;
  if(d.type!=='tree'){x0=d.x-2;x1=d.x+2;y0=d.y-4;y1=d.y+1}
  decorCtx.clearRect(x0*TPU,y0*TPU,(x1-x0+1)*TPU,(y1-y0+1)*TPU);
}
function drawDecor(d){
  if(d.type==='tree'){
    const t=d.ref,x=d.x,gy=d.y;
    dpx(x-0.45,gy-t.h,0.9,t.h,'#5a4028');
    dpx(x-0.45,gy-t.h,0.35,t.h,'#4c3520');
    const r=Math.round(t.r),cy=gy-t.h;
    for(let dy=-r;dy<=r+1;dy++)for(let dx=-r;dx<=r;dx++){
      if(dx*dx+dy*dy*1.3<=r*r){
        const h=hash2(x+dx,gy+dy,77);
        const cols=['#3f6b30','#4c7c38','#578a40','#365c2a'];
        dpx(x+dx-0.5,cy+dy-0.5,1,1,cols[(h*cols.length)|0]);
      }
    }
    for(let b=0;b<t.berries;b++){
      const a=hash2(x,b,91)*6.28,rr=hash2(x,b,92)*r*0.8;
      dpx(x+Math.cos(a)*rr-0.2,cy+Math.sin(a)*rr*0.7-0.2,0.45,0.45,'#c23b4a');
    }
  }else if(d.type==='bush'){
    for(let dx=-2;dx<=2;dx++)for(let dy=-2;dy<=0;dy++){
      if(dx*dx+dy*dy*1.6<=3.2){const h=hash2(d.x+dx,d.y+dy,55);
        dpx(d.x+dx-0.5,d.y+dy-0.5,1,1,h<.5?'#3f6b30':'#4c7c38')}
    }
  }else if(d.type==='flower'){
    dpx(d.x-0.1,d.y-2,0.2,2,'#4f8a3d');
    if(d.bloom){
      const cols=['#e07a9a','#e8c85a','#e8e2d0','#b07ad0'];
      dpx(d.x-0.45,d.y-2.7,0.9,0.9,cols[(d.s*cols.length)|0]);
      dpx(d.x-0.15,d.y-2.4,0.3,0.3,'#f0d060');
    }else dpx(d.x-0.2,d.y-2.4,0.4,0.5,'#6aa04a');
  }else if(d.type==='tuft'){
    const h=hash2(d.x,d.y,33);
    dpx(d.x-0.3,d.y-1-h*0.6,0.22,1+h*0.6,'#4f7c34');
    dpx(d.x+0.1,d.y-1.2-h*0.4,0.22,1.2+h*0.4,'#578a3c');
    if(h>0.6)dpx(d.x-0.05,d.y-1.5,0.2,1.5,'#46692f');
  }
}
function bakeDecorAll(){decorCtx.clearRect(0,0,decorCv.width,decorCv.height);for(const d of decor)drawDecor(d)}
function markDecor(d){clearDecor(d);drawDecor(d)}
function killDecor(d){ // poison
  const i=decor.indexOf(d);if(i>=0)decor.splice(i,1);clearDecor(d);
}

/* ---------- entity drawing ---------- */
const ANT_MAPS=[
 [["................","............a...","...........aa...","..........hhh...","..oooo....hheh..",".oooooo..ohhhh..",".odddooooolhh...","..dd.oo..oo.....",".l...l...l...l..","..l...l...l...l.","................","................"],
  ["................","............a...","...........aa...","..........hhh...","..oooo....hheh..",".oooooo..ohhhh..",".odddooooolhh...","..dd.oo..oo.....","..l...l...l...l.",".l...l...l...l..","................","................"]],
 [["................","............a...","...........aa...","..........hhh...","..oooo....hhehm.",".oooooo..ohhhm..",".odddooooolhhm..","..dd.oo..oo.....",".l...l...l...l..","..l...l...l...l.","................","................"],
  ["................","............a...","...........aa...","..........hhh...","..oooo....hhehm.",".oooooo..ohhhm..",".odddooooolhhm..","..dd.oo..oo.....","..l...l...l...l.",".l...l...l...l..","................","................"]],
 [["................","...........g.g..","...........gag..","..........Wgg...","..WWoo...Whheh..",".WWoooW..ohhhh..",".odddooooolhh...","..dd.oo..oo.....",".l...l...l...l..","..l...l...l...l.","................","................"],
  ["................","...........g.g..","...........gag..","..........Wgg...","..WWoo...Whheh..",".WWoooW..ohhhh..",".odddooooolhh...","..dd.oo..oo.....","..l...l...l...l.",".l...l...l...l..","................","................"]],
 [["................","............a...","...........aa...","..........hhh...","..oooo....hheh..",".oooooo..ohhhh..",".odddooooolhh...","..dd.oo..oo.....",".l...l...l...l..","..l...l...l...l.","................","................"],
  ["................","............a...","...........aa...","..........hhh...","..oooo....hheh..",".oooooo..ohhhh..",".odddooooolhh...","..dd.oo..oo.....","..l...l...l...l.",".l...l...l...l..","................","................"]],
];
const ANT_PAL=[
 {o:'#9c6238',d:'#6e4322',h:'#7a4a28',e:'#1a120a',l:'#4a3018',a:'#4a3018'},
 {o:'#7c3f22',d:'#542a14',h:'#5a2c16',e:'#140c06',l:'#3a2410',a:'#3a2410',m:'#d8c0a0'},
 {o:'#b07a3e',d:'#8a5a28',h:'#8a5a28',e:'#1a120a',l:'#5a3a1c',a:'#5a3a1c',g:'#ffd75e',W:'rgba(207,196,232,0.62)'},
 {o:'#5a241c',d:'#3a1610',h:'#401a12',e:'#ff5030',l:'#2a100a',a:'#2a100a'},
];
const ANT_SPR=[[],[],[],[]];
function bakeAntSprites(){
  for(let r=0;r<4;r++){
    ANT_SPR[r]=[];
    for(const mp of ANT_MAPS[r]){
      const sc=document.createElement('canvas');sc.width=16;sc.height=12;
      const c=sc.getContext('2d');
      for(let y=0;y<12;y++){const row=mp[y];
        for(let x=0;x<16;x++){const ch=row[x];if(ch==='.')continue;
          c.fillStyle=ANT_PAL[r][ch]||'#f0f';c.fillRect(x,y,1,1);}}
      ANT_SPR[r].push(sc);
    }
  }
}
function lp(a,ox,oy,w,h,col){ // ant-local pixel (flipped by facing)
  const fx=a.fx>=0?1:-1;
  px(a.x+(fx>0?ox:-ox-w),a.y+oy+(a.bob||0),w,h,col);
}
function drawAnt(a){
  const q=a.role===2?1.5:a.role===1?1.15:1;
  const bob=Math.sin(a.anim*9)*0.035*q;
  a.bob=bob;
  const spr=ANT_SPR[a.role][(Math.sin(a.anim*14)>0)?1:0];
  const t=curTS();
  const ww=1.35*q,wh=ww*0.75;
  if(spr){
    const sx=(a.x-cam.x)*t+vw/2,sy=(a.y-cam.y)*t+vh/2+bob*t;
    ctx.save();
    ctx.translate(Math.round(sx),Math.round(sy));
    if(a.fx<0)ctx.scale(-1,1);
    ctx.drawImage(spr,Math.round(-ww*t/2),Math.round(-wh*t/2),
      Math.max(3,Math.round(ww*t)),Math.max(3,Math.round(wh*t)));
    ctx.restore();
  }
  if(a.carry){const c=FOODCOL[a.carry]||'#fff';lp(a,-0.16,-0.62*q,0.34,0.34,c)}
  if(a.carryDirt)lp(a,-0.16,-0.6,0.32,0.3,'#6b4a2e');
  if(a.hp<a.maxhp){ // hurt flash
    if((frameN>>2)%2===0)lp(a,-0.5*q,-0.2*q,1.1*q,0.5*q,'rgba(255,80,60,.25)');
  }
}
function drawSpider(s){
  const ph=Math.sin(s.anim*12)>0?1:-1;
  const fx=s.fx>=0?1:-1;
  const lx=(ox,oy,w,h,c)=>px(s.x+(fx>0?ox:-ox-w),s.y+oy,w,h,c);
  for(let i=0;i<3;i++){
    lx(-0.55,(-0.1+i*0.14)*1,0.16,0.08,'#1c1916');
    lx(0.4,(-0.1+i*0.14)*1,0.16,0.08,'#1c1916');
  }
  lx(-0.42,-0.24,0.5,0.44,'#26221e');
  lx(0.08,-0.16,0.26,0.28,'#1c1916');
  lx(0.24,-0.1,0.07,0.07,'#d04030');
  lx(-0.3,-0.16,0.14,0.1,'#6e2a2a');
  if(s.hp<s.maxhp&&(frameN>>2)%2===0)lx(-0.42,-0.24,0.76,0.44,'rgba(255,80,60,.22)');
}
function drawItem(it){
  const t=it.t,x=it.x,y=it.y;
  if(t==='gem'){
    px(x-0.16,y-0.16,0.32,0.32,'#e6b23e');px(x-0.06,y-0.26,0.12,0.12,'#ffe08a');
    if((frameN>>3)%3===0)px(x+0.1,y-0.1,0.1,0.1,'#fff');
  }else if(t==='berry'){px(x-0.16,y-0.12,0.32,0.32,'#c23b4a');px(x-0.02,y-0.24,0.1,0.14,'#4f8a3d')}
  else if(t==='sugar'){px(x-0.14,y-0.1,0.16,0.16,'#ece5d2');px(x+0.02,y-0.16,0.14,0.14,'#ddd5c0')}
  else if(t==='beetle'){px(x-0.26,y-0.14,0.52,0.3,'#3a2a1c');px(x-0.2,y-0.1,0.4,0.1,'#5d452a');
    px(x-0.34,y-0.06,0.1,0.06,'#2a1e14');px(x+0.24,y-0.06,0.1,0.06,'#2a1e14')}
  else if(t==='leaf'){px(x-0.22,y-0.1,0.44,0.22,'#5f9a43');px(x-0.02,y-0.16,0.06,0.1,'#41702c')}
  else if(t==='seed'){px(x-0.1,y-0.1,0.2,0.2,'#b09a5a')}
}
function drawBrood(b){
  if(b.st===0){px(b.x-0.13,b.y-0.18,0.26,0.36,'#f0ead8');px(b.x-0.06,b.y-0.1,0.12,0.16,'#ddd5c0')}
  else if(b.st===1){const w=Math.sin(simTime*4+b.x)*0.05;
    px(b.x-0.2,b.y-0.12+w,0.4,0.24,'#e8d9a0');px(b.x+0.14,b.y-0.1+w,0.14,0.16,'#c9b07a')}
  else{px(b.x-0.2,b.y-0.15,0.4,0.3,'#c9b07a');px(b.x-0.12,b.y-0.08,0.24,0.16,'#b09a62')}
}

/* ---------- overlays ---------- */
function drawBeacons(){
  for(const b of beacons){
    const t=curTS(),sx=(b.x-cam.x)*t+vw/2,sy=(b.y-cam.y)*t+vh/2;
    if(sx<-60||sy<-60||sx>vw+60||sy>vh+60)continue;
    const pulse=0.6+0.4*Math.sin(simTime*4+b.x);
    const col=b.type==='dig'?'255,200,90':b.type==='gather'?'120,220,90':'240,90,70';
    ctx.strokeStyle=`rgba(${col},${0.5*pulse+0.25})`;ctx.lineWidth=Math.max(1,t*0.12);
    ctx.beginPath();ctx.arc(sx,sy,t*2.1*(0.9+0.1*pulse),0,7);ctx.stroke();
    ctx.fillStyle=`rgba(${col},.9)`;
    if(b.type==='dig'){ctx.fillRect(sx-t*0.5,sy-t*0.5,t,t*0.3);ctx.fillRect(sx-t*0.15,sy-t*0.5,t*0.3,t)}
    else if(b.type==='gather'){ctx.fillRect(sx-t*0.5,sy-t*0.15,t*0.35,t*0.35);ctx.fillRect(sx+t*0.1,sy-t*0.4,t*0.35,t*0.35);ctx.fillRect(sx-t*0.1,sy+t*0.15,t*0.35,t*0.35)}
    else{ctx.fillRect(sx-t*0.45,sy-t*0.45,t*0.9,t*0.25);ctx.fillRect(sx-t*0.12,sy-t*0.45,t*0.25,t*0.9)}
    ctx.fillStyle=`rgba(${col},.14)`;
    ctx.beginPath();ctx.arc(sx,sy,t*2.1,0,7);ctx.fill();
  }
}
function drawPoison(){
  for(const p of pois){
    const t=curTS(),sx=(p.x-cam.x)*t+vw/2,sy=(p.y-cam.y)*t+vh/2,r=p.r*t;
    if(sx<-r||sy<-r||sx>vw+r||sy>vh+r)continue;
    const pulse=0.75+0.25*Math.sin(simTime*5+p.x);
    ctx.fillStyle=`rgba(96,170,60,${0.2*pulse*Math.min(1,p.life/4)})`;
    ctx.beginPath();ctx.arc(sx,sy,r,0,7);ctx.fill();
    ctx.strokeStyle=`rgba(140,220,90,${0.4*Math.min(1,p.life/4)})`;ctx.lineWidth=Math.max(1,t*0.1);
    ctx.beginPath();ctx.arc(sx,sy,r*pulse,0,7);ctx.stroke();
  }
}
function computeSkyLight(){
  skyD.fill(250);
  let qh=0,qt=0;const q=SKYQ;
  for(let x=0;x<TW;x++)for(let y=0;y<surfaceY[x];y++){
    const i=idx(x,y);if(tiles[i]===T.AIR){skyD[i]=0;q[qt++]=i}
  }
  while(qh<qt){
    const i=q[qh++],d=skyD[i];if(d>=22)continue;
    const x=i%TW;
    for(let k=0;k<4;k++){
      const nx=x+NB4[k][0],ny=((i/TW)|0)+NB4[k][1];
      if(nx<0||ny<0||nx>=TW||ny>=TH)continue;
      const ni=ny*TW+nx;
      if(tiles[ni]===T.AIR&&skyD[ni]>d+1){skyD[ni]=d+1;q[qt++]=ni}
    }
  }
  skyDirty=false;
}
const SKYQ=new Int32Array(TW*TH);
function computeLight(){
  const day=dayLight(),d=lightImg.data;
  const glows=[{x:rooms.queen.x,y:rooms.queen.y,r:9,s:0.5}];
  for(const b of beacons)glows.push({x:b.x,y:b.y,r:6,s:0.42});
  for(let y=0;y<TH;y++){
    for(let x=0;x<TW;x++){
      const i=y*TW+x;let L;
      if(y<surfaceY[x])L=0.16+0.84*day;
      else{
        L=0.1*(0.35+0.65*day);
        const sd=skyD[i];
        if(sd<250)L=Math.max(L,0.05+(1-sd/22)*(0.22+0.78*day));
      }
      for(const g of glows){
        const dd=(x-g.x)*(x-g.x)+(y-g.y)*(y-g.y);
        if(dd<g.r*g.r)L+=g.s*(1-dd/(g.r*g.r));
      }
      if(L>1)L=1;
      const o=i*4;d[o]=6;d[o+1]=8;d[o+2]=16;d[o+3]=(1-L)*236;
    }
  }
  lightCtx.putImageData(lightImg,0,0);
  lightDirty=false;
}
function updatePheroCanvas(){
  const d=pheroImg.data;
  for(let i=0;i<TW*TH;i++){
    const f=foodP[i],al=alarmP[i],o=i*4;
    if(f<3&&al<3){d[o+3]=0;continue}
    let r=0,g=0,b=0,a=0;
    if(f>=3){g=Math.min(150,f*0.7);b=Math.min(70,f*0.3);a=Math.min(110,f*0.55)}
    if(al>=3){r=Math.min(220,al*0.9);g=Math.max(g,al*0.25);b=Math.max(b,al*0.2);a=Math.max(a,Math.min(140,al*0.7))}
    d[o]=r;d[o+1]=g;d[o+2]=b;d[o+3]=a;
  }
  pheroCtx.putImageData(pheroImg,0,0);
}

/* ---------- main render ---------- */
function render(dtR){
  const t=curTS();ts=t;
  clampCam();
  const left=cam.x-vw/(2*t),top=cam.y-vh/(2*t);
  ctx.imageSmoothingEnabled=false;
  drawSky();
  drawClouds(dtR||0.016);
  drawHills();
  // terrain (baked canvases, nearest-neighbour upscale)
  ctx.drawImage(solidCv,left*TPU,top*TPU,(vw/t)*TPU,(vh/t)*TPU,0,0,vw,vh);
  ctx.drawImage(waterCv,left*TPU,top*TPU,(vw/t)*TPU,(vh/t)*TPU,0,0,vw,vh);
  ctx.drawImage(decorCv,left*TPU,top*TPU,(vw/t)*TPU,(vh/t)*TPU,0,0,vw,vh);
  // pheromone overlay
  ctx.globalAlpha=0.5;
  ctx.drawImage(pheroCv,left,top,vw/t,vh/t,0,0,vw,vh);
  ctx.globalAlpha=1;
  // stored food + items + brood + creatures
  for(const s of storedSpr)px(s.x-0.11,s.y-0.11,0.22,0.22,FOODCOL[s.t]||'#a88');
  for(const it of items)drawItem(it);
  for(const b of brood)drawBrood(b);
  for(const s of spiders)drawSpider(s);
  for(const a of ants)drawAnt(a);
  // particles
  for(const p of parts){
    ctx.globalAlpha=clamp(p.life/p.max,0,1);
    px(p.x,p.y,p.sz,p.sz,p.col);
  }
  ctx.globalAlpha=1;
  // lighting
  if(lightDirty||lightTimer>0.22){computeLight();lightTimer=0}
  ctx.drawImage(lightCv,left,top,vw/t,vh/t,0,0,vw,vh);
  // glowing overlays above darkness
  drawPoison();
  drawBeacons();
  // selection
  if(selected){
    const sx=(selected.x-cam.x)*t+vw/2,sy=(selected.y-cam.y)*t+vh/2;
    ctx.strokeStyle=`rgba(255,220,120,${0.6+0.4*Math.sin(simTime*6)})`;
    ctx.lineWidth=Math.max(1,t*0.1);
    ctx.beginPath();ctx.arc(sx,sy,t*0.9,0,7);ctx.stroke();
  }
  // rain (screen space)
  drawRain(dtR||0.016);
  // tints
  const day=dayLight();
  if(day<0.9){ctx.fillStyle=`rgba(8,12,34,${((1-day)*0.28).toFixed(3)})`;ctx.fillRect(0,0,vw,vh)}
  if(weather.intensity>0.02){ctx.fillStyle=`rgba(40,58,84,${(weather.intensity*0.16).toFixed(3)})`;ctx.fillRect(0,0,vw,vh)}
  if(weather.flash>0){ctx.fillStyle=`rgba(255,255,255,${(weather.flash*0.4).toFixed(3)})`;ctx.fillRect(0,0,vw,vh)}
  if(cam.shake>0){const sh=cam.shake;
    cv.style.transform='translate('+Math.round((Math.random()-.5)*sh*16)+'px,'+Math.round((Math.random()-.5)*sh*16)+'px)';}
  else if(cv.style.transform)cv.style.transform='';
}
let lightTimer=0;
function surfaceScreenY(sx){
  const wx=cam.x+(sx-vw/2)/curTS();
  const cxi=clamp(wx|0,0,TW-1);
  return(surfaceY[cxi]-cam.y)*curTS()+vh/2;
}
function drawRain(dt){
  const it=weather.intensity;
  const want=Math.min(240,(it*240*quality)|0);
  while(dropsArr.length<want)dropsArr.push({x:Math.random()*vw,y:Math.random()*vh,v:vh*(0.9+Math.random()*0.7),l:vh*(0.012+Math.random()*0.02)});
  if(dropsArr.length>want)dropsArr.length=want;
  if(it<0.03){dropsArr.length=0;return}
  ctx.fillStyle='rgba(158,190,235,.55)';
  const slant=weather.wind*vh*0.03;
  for(const d of dropsArr){
    d.y+=d.v*dt*(0.6+it*0.7);d.x+=slant*dt*8;
    if(d.x>vw+10)d.x-=vw+20;if(d.x<-10)d.x+=vw+20;
    const sy=surfaceScreenY(d.x);
    if(d.y>sy){
      // splash into the world
      const wx=cam.x+(d.x-vw/2)/curTS();
      addParts(wx,surfaceY[clamp(wx|0,0,TW-1)]-0.3,1,'#9fc4e8',1.2,1.4);
      d.y=-vh*0.05;d.x=Math.random()*vw;
      continue;
    }
    ctx.fillRect(d.x,d.y,Math.max(1,vh*0.0016),d.l);
  }
}
const dropsArr=[];

/* ---------- HUD ---------- */
let hudT=0;
function syncHUD(){
  let w=0,s=0,q=0,r=0;
  for(const a of ants){if(a.role===0)w++;else if(a.role===1)s++;else if(a.role===2)q++;else r++}
  $('statPop').innerHTML=`🐜 <b>${w+s+q}</b> <span class="dim">👑${q} ⚔${s} 🥚${brood.length}${r?` ☠${r}`:''}</span>`;
  $('statFood').innerHTML=`🍎 <b>${stock|0}</b> <span class="dim">/50</span>`;
  $('statGem').innerHTML=`✦ <b>${gems}</b> <span class="dim">mounds ${moundCount}</span>`;
  const hr=Math.floor(((timeOfDay+0.25)%1)*24),mn=Math.floor((((timeOfDay+0.25)%1)*24%1)*60);
  const icon=dayLight()>0.5?'☀️':'🌙';
  const wIco=weather.intensity>0.75?'⛈':weather.intensity>0.05?'🌧':icon;
  $('statTime').textContent=`${wIco} Day ${dayCount} · ${String(hr).padStart(2,'0')}:${String(mn).padStart(2,'0')} · ${Math.round(fpsAvg)}fps`;
}