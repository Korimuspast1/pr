/* =====================================================================
   INPUT · UI · MAIN LOOP
   ===================================================================== */
const TOOLS=[
  {id:'pan',icon:'✋',label:'Move'},
  {id:'dig',icon:'⛏️',label:'Dig'},
  {id:'fill',icon:'🧱',label:'Fill'},
  {id:'ant',icon:'🐜',label:'Ants'},
  {id:'food',icon:'🍎',label:'Food'},
  {id:'hazard',icon:'☠️',label:'Threats'},
  {id:'beacon',icon:'📍',label:'Orders'},
  {id:'cmd',icon:'✨',label:'Magic'},
  {id:'sky',icon:'🌦️',label:'Sky'},
  {id:'inspect',icon:'🔎',label:'Inspect'}];
let tool='dig',panelOpen=false,currentPanel=null;
let subAnt='worker',subFood='berry',subHaz='spider',subBeacon='dig',subCmd='dighere',subFill=T.DIRT,subBrush=1;

/* ---------- toast ---------- */
let toastT=null;
function toast(msg,ms){
  const el=$('toast');el.textContent=msg;
  el.classList.remove('hidden');el.style.opacity='1';
  if(toastT)clearTimeout(toastT);
  toastT=setTimeout(()=>{el.style.opacity='0';
    setTimeout(()=>el.classList.add('hidden'),320)},ms||2400);
}

/* ---------- toolbar & panel ---------- */
function buildToolbar(){
  const tb=$('toolbar');
  for(const t of TOOLS){
    const b=document.createElement('button');
    b.className='tbtn';b.id='tb_'+t.id;
    b.innerHTML=t.icon+'<span>'+t.label+'</span>';
    b.addEventListener('click',()=>setTool(t.id));
    tb.appendChild(b);
  }
}
function setTool(id){
  unlockAudio();playSfx('click',0.55);
  tool=id;
  document.querySelectorAll('.tbtn').forEach(b=>b.classList.toggle('active',b.id==='tb_'+id));
  if(panelOpen&&currentPanel===id)closePanel();
  else openPanel(id);
}
function closePanel(){panelOpen=false;currentPanel=null;$('panel').classList.remove('open')}
function mkChip(label,active,fn,cls){
  const c=document.createElement('button');
  c.className='chip'+(active?' active'+(cls?' '+cls:''):'');
  c.textContent=label;
  if(fn)c.addEventListener('click',()=>{unlockAudio();playSfx('click',0.5);fn()});
  $('panelChips').appendChild(c);
  return c;
}
function sep(){const s=document.createElement('div');s.className='sep';$('panelChips').appendChild(s)}
function openPanel(id){
  panelOpen=true;currentPanel=id;
  const P=$('panelChips');P.innerHTML='';
  $('panelTitle').textContent=(TOOLS.find(t=>t.id===id)||{}).label||'Tool';
  const refresh=()=>openPanel(id);
  if(id==='dig'){
    mkChip('⛏ Drag through soil to tunnel. Bedrock is eternal.',false,null);
  }else if(id==='fill'){
    mkChip('🟤 Dirt',subFill===T.DIRT,()=>{subFill=T.DIRT;refresh()});
    mkChip('🟠 Clay',subFill===T.CLAY,()=>{subFill=T.CLAY;refresh()});
    mkChip('⬜ Stone',subFill===T.STONE,()=>{subFill=T.STONE;refresh()});
    sep();
    mkChip('1×',subBrush===1,()=>{subBrush=1;refresh()});
    mkChip('3×3',subBrush===3,()=>{subBrush=3;refresh()});
    sep();
    mkChip('🧱 Drag to build mounds & walls',false,null);
  }else if(id==='ant'){
    mkChip('🐜 Worker',subAnt==='worker',()=>{subAnt='worker';refresh()});
    mkChip('⚔ Soldier',subAnt==='soldier',()=>{subAnt='soldier';refresh()});
    mkChip('👑 Queen',subAnt==='queen',()=>{subAnt='queen';refresh()},'gold');
    sep();
    mkChip('Colony: '+ants.filter(a=>a.role!==3).length+' / '+MAXANTS,false,null);
  }else if(id==='food'){
    mkChip('🫐 Berry',subFood==='berry',()=>{subFood='berry';refresh()});
    mkChip('🍚 Sugar',subFood==='sugar',()=>{subFood='sugar';refresh()});
    mkChip('🪲 Beetle',subFood==='beetle',()=>{subFood='beetle';refresh()});
    mkChip('🍃 Leaf',subFood==='leaf',()=>{subFood='leaf';refresh()});
    mkChip('✦ Gem',subFood==='gem',()=>{subFood='gem';refresh()},'gold');
  }else if(id==='hazard'){
    mkChip('🕷 Spider',subHaz==='spider',()=>{subHaz='spider';refresh()},'warn');
    mkChip('⚔ Rival Colony',subHaz==='rival',()=>{subHaz='rival';refresh()},'warn');
    mkChip('🌊 Water Flood',subHaz==='flood',()=>{subHaz='flood';refresh()},'warn');
    mkChip('☠ Poison',subHaz==='poison',()=>{subHaz='poison';refresh()},'warn');
  }else if(id==='beacon'){
    mkChip('⛏ Dig Here',subBeacon==='dig',()=>{subBeacon='dig';refresh()});
    mkChip('🍎 Gather Here',subBeacon==='gather',()=>{subBeacon='gather';refresh()});
    mkChip('⚔ Attack Here',subBeacon==='attack',()=>{subBeacon='attack';refresh()},'warn');
    sep();
    mkChip('🧹 Clear All Orders',false,()=>{beacons=[];lightDirty=true;toast('Orders cleared.')});
  }else if(id==='cmd'){
    mkChip('⛏ Dig Here',subCmd==='dighere',()=>{subCmd='dighere';refresh()});
    mkChip('🕳 Shaft',subCmd==='shaft',()=>{subCmd='shaft';refresh()});
    mkChip('🏛 Chamber',subCmd==='room',()=>{subCmd='room';refresh()});
    mkChip('🪜 Stairs',subCmd==='stairs',()=>{subCmd='stairs';refresh()});
    sep();
    mkChip('🌳 Plant Tree',subCmd==='tree',()=>{subCmd='tree';refresh()});
    mkChip('🌸 Bloom',subCmd==='bloom',()=>{subCmd='bloom';refresh()});
    mkChip('🍎 Food Drop',subCmd==='fooddrop',()=>{subCmd='fooddrop';refresh()});
    sep();
    mkChip('💥 Quake',subCmd==='quake',()=>{subCmd='quake';refresh()},'warn');
    mkChip('⚡ Lightning',subCmd==='lightning',()=>{subCmd='lightning';refresh()},'warn');
    mkChip('👑 Found Colony',subCmd==='colony',()=>{subCmd='colony';refresh()},'gold');
    sep();
    mkChip('Tap anywhere — the command obeys.',false,null);
  }else if(id==='sky'){
    mkChip('☀️ Sunny',weather.target<0.05,()=>{setWeather('clear');refresh()},'gold');
    mkChip('🌧 Rain',weather.target>=0.05&&weather.target<0.85,()=>{setWeather('rain');refresh()});
    mkChip('⛈ Storm',weather.target>=0.85,()=>{setWeather('storm');refresh()});
    sep();
    const sl=document.createElement('input');
    sl.type='range';sl.min='0';sl.max='100';sl.value=String(Math.round(weather.target*100));
    sl.addEventListener('input',()=>{weather.target=sl.value/100;
      weather.state=weather.target>0.05?'rain':'clear';weather.timer=9999});
    P.appendChild(sl);
    sep();
    mkChip('1×',speed===1,()=>{setSpeed(1);refresh()});
    mkChip('2×',speed===2,()=>{setSpeed(2);refresh()});
    mkChip('5×',speed===5,()=>{setSpeed(5);refresh()});
    sep();
    mkChip('♻️ Regenerate World',false,()=>{genWorld();playSfx('big',0.9);toast('🌍 A brand new world is born!');refresh()});
    mkChip('🧹 Clear World',false,()=>{clearWorld();playSfx('death',0.7,0.8);refresh()},'warn');
  }else if(id==='inspect'){
    mkChip('🔎 Tap any ant, spider or rival to read its mind.',false,null);
    mkChip('Deselect',false,()=>{selected=null;trackSel=false;updateInspectCard()});
  }
  $('panel').classList.add('open');
}
function setWeather(kind){
  unlockAudio();
  if(kind==='rain')playSfx('rain',0.7);
  if(kind==='storm'){playSfx('rain',0.9);playSfx('thunder',0.8,0.9)}
  if(kind==='clear'){weather.state='clear';weather.target=0;weather.timer=140+Math.random()*160}
  else if(kind==='rain'){weather.state='rain';weather.target=0.55+Math.random()*0.2;weather.timer=90+Math.random()*90}
  else{weather.state='rain';weather.target=1;weather.timer=70+Math.random()*70}
}
function setSpeed(s){
  speed=s;
  const c=$('speedChip');
  c.textContent='⏩ '+s+'x';
  c.classList.toggle('hidden',s===1);
}

/* ---------- tool application ---------- */
function applyBrush(wx,wy){
  const offs=subBrush===1?[0]:[-1,0,1];
  for(const dy of offs)for(const dx of offs){
    const x=(wx|0)+dx,y=(wy|0)+dy;
    if(!inB(x,y))continue;
    const i=idx(x,y);
    if(tool==='dig'){
      const t=tiles[i];
      if(t!==T.AIR&&t!==T.BEDROCK)breakTile(x,y,null);
    }else{
      if(tiles[i]===T.AIR&&y<TH-1)setTile(x,y,subFill);
    }
  }
}
function applyTap(wx,wy){
  if(tool==='ant'){
    if(subAnt!=='queen'&&ants.filter(a=>a.role!==3).length>=MAXANTS){toast('Colony at capacity ('+MAXANTS+')');return}
    const p=grounded(wx,wy);
    const a=spawnAnt(subAnt,p.x,p.y);
    if(a){addParts(p.x,p.y,4,'#ffd98a',1.5,1);
      if(subAnt==='queen')toast('👑 A new queen arrives — she needs a chamber and food.');
      else if(subAnt==='soldier')toast('⚔ Soldier deployed. She guards the tunnels.');
      else toast('🐜 Worker hatched into the world.');}
  }else if(tool==='food'){
    const p=grounded(wx,wy);
    spawnItem(subFood,p.x,p.y);
    addParts(p.x,p.y,3,FOODCOL[subFood]||'#fff',1.2,0.9);
  }else if(tool==='hazard'){
    if(subHaz==='spider'){
      if(spiders.length>=MAXSPIDERS){toast('Spider limit reached.');return}
      spawnSpider(wx,wy);toast('🕷 A spider skitters in… the soldiers take notice.');
    }
    else if(subHaz==='rival')spawnRivalColony(wx,wy);
    else if(subHaz==='flood')floodAt(wx,wy);
    else poisonAt(wx,wy);
  }else if(tool==='beacon'){
    placeBeacon(clamp(wx,1,TW-2),clamp(wy,-20,TH-2),subBeacon);
  }else if(tool==='cmd'){
    unlockAudio();
    runCmd(subCmd,wx,wy);
  }else if(tool==='inspect'){
    let best=null,bd=3.2;
    for(const a of ants){const d=dist2(wx,wy,a.x,a.y);if(d<bd){bd=d;best=a}}
    for(const s of spiders){const d=dist2(wx,wy,s.x,s.y);if(d<bd){bd=d;best=s}}
    selected=best;trackSel=false;
    if(best)updateInspectCard();
    else $('inspect').classList.add('hidden');
  }
}

/* ---------- multi-touch input ---------- */
const ptrs=new Map();
let gest=null;
function evPos(e){
  const r=cv.getBoundingClientRect();
  return{x:(e.clientX-r.left)*(cv.width/r.width),y:(e.clientY-r.top)*(cv.height/r.height)};
}
function bindInput(){
  cv.addEventListener('pointerdown',e=>{
    e.preventDefault();
    unlockAudio();hideNativeChrome();
    try{cv.setPointerCapture(e.pointerId)}catch(_){}
    const p=evPos(e);ptrs.set(e.pointerId,p);
    if(ptrs.size===1){
      const w=screenToWorld(p.x,p.y);
      if(tool==='pan')gest={mode:'pan',lx:p.x,ly:p.y};
      else if(tool==='dig'||tool==='fill'){gest={mode:'apply',lx:p.x,ly:p.y,lw:w};applyBrush(w.x,w.y)}
      else{gest={mode:'tap'};applyTap(w.x,w.y)}
    }else if(ptrs.size===2){
      const ps=[...ptrs.values()];
      const mx=(ps[0].x+ps[1].x)/2,my=(ps[0].y+ps[1].y)/2;
      gest={mode:'pinch',d0:Math.max(24,Math.hypot(ps[0].x-ps[1].x,ps[0].y-ps[1].y)),
        z0:cam.zoom,w0:screenToWorld(mx,my)};
    }
  },{passive:false});
  cv.addEventListener('pointermove',e=>{
    if(!ptrs.has(e.pointerId))return;
    e.preventDefault();
    const p=evPos(e);ptrs.set(e.pointerId,p);
    if(!gest)return;
    if(gest.mode==='pinch'&&ptrs.size>=2){
      const ps=[...ptrs.values()];
      const d=Math.max(24,Math.hypot(ps[0].x-ps[1].x,ps[0].y-ps[1].y));
      const mx=(ps[0].x+ps[1].x)/2,my=(ps[0].y+ps[1].y)/2;
      cam.zoom=clamp(gest.z0*d/gest.d0,0.42,3.4);
      const t=curTS();
      cam.x=gest.w0.x-(mx-vw/2)/t;
      cam.y=gest.w0.y-(my-vh/2)/t;
      clampCam();
    }else if(gest.mode==='pan'){
      const t=curTS();
      cam.x-=(p.x-gest.lx)/t;cam.y-=(p.y-gest.ly)/t;
      clampCam();gest.lx=p.x;gest.ly=p.y;
    }else if(gest.mode==='apply'){
      const w=screenToWorld(p.x,p.y);
      if(tool==='dig'||tool==='fill'){
        const dx=w.x-gest.lw.x,dy=w.y-gest.lw.y,d=Math.hypot(dx,dy);
        const steps=Math.min(24,Math.max(1,Math.ceil(d/0.45)));
        for(let s=1;s<=steps;s++)applyBrush(gest.lw.x+dx*s/steps,gest.lw.y+dy*s/steps);
        gest.lw=w;
      }
    }
  },{passive:false});
  const endPtr=e=>{
    ptrs.delete(e.pointerId);
    if(ptrs.size===0)gest=null;
    else if(ptrs.size===1&&gest&&gest.mode==='pinch'){
      const p=[...ptrs.values()][0];
      if(tool==='pan')gest={mode:'pan',lx:p.x,ly:p.y};
      else if(tool==='dig'||tool==='fill')gest={mode:'apply',lx:p.x,ly:p.y,lw:screenToWorld(p.x,p.y)};
      else gest={mode:'none'};
    }
  };
  cv.addEventListener('pointerup',endPtr);
  cv.addEventListener('pointercancel',endPtr);
  cv.addEventListener('wheel',e=>{
    e.preventDefault();
    const p=evPos(e);
    zoomAt(p.x,p.y,e.deltaY<0?1.13:1/1.13);
  },{passive:false});
  document.addEventListener('contextmenu',e=>e.preventDefault());
  document.addEventListener('gesturestart',e=>e.preventDefault());
  window.addEventListener('keydown',e=>{
    const k=e.key,st=5/cam.zoom;
    if(k==='Escape'){closePanel();selected=null;trackSel=false;updateInspectCard();$('help').classList.add('hidden')}
    else if(k==='ArrowLeft'||k==='a')cam.x-=st;
    else if(k==='ArrowRight'||k==='d')cam.x+=st;
    else if(k==='ArrowUp'||k==='w')cam.y-=st;
    else if(k==='ArrowDown'||k==='s')cam.y+=st;
    else if(k==='+'||k==='=')zoomAt(vw/2,vh/2,1.15);
    else if(k==='-'||k==='_')zoomAt(vw/2,vh/2,1/1.15);
    else if(k>='1'&&k<='9'){const t=TOOLS[+k-1];if(t)setTool(t.id)}
    else if(k==='0'){const t=TOOLS[9];if(t)setTool(t.id)}
    else return;
    clampCam();
  });
}

/* ---------- inspect card ---------- */
function updateInspectCard(){
  const el=$('inspect');
  if(!selected||selected.dead||selected.hp<=0){el.classList.add('hidden');return}
  el.classList.remove('hidden');
  const s=selected;
  const names=['Worker Ant','Soldier Ant','Queen 👑','Rival Ant ⚔'];
  $('insName').textContent=s.kind==='spider'?('Spider 🕷 #'+s.id):(names[s.role]+' #'+s.id);
  $('insHp').style.width=clamp(s.hp/s.maxhp*100,0,100)+'%';
  const hunWrap=$('insHun').parentElement;
  if(s.kind==='ant'&&s.role<2){hunWrap.style.display='';$('insHun').style.width=clamp(s.hun,0,100)+'%'}
  else hunWrap.style.display='none';
  const cx=clamp(s.x|0,0,TW-1);
  const depth=Math.round(s.y-surfaceY[cx]);
  let info='<b>Task:</b> '+(s.task||'—');
  if(s.chewing)info+='<br><b>Chewing:</b> '+s.chewing;
  if(s.carry)info+='<br><b>Carrying:</b> '+s.carry;
  if(s.carryDirt)info+='<br><b>Carrying:</b> dirt ⛰';
  if(s.order)info+='<br><b>Order:</b> '+s.order.type+' beacon';
  info+='<br><b>Depth:</b> '+(depth>0?depth+' tiles down':depth<0?(-depth)+' tiles up':'surface');
  if(s.kind==='spider')info+='<br><b>Habitat:</b> surface hunter';
  $('insInfo').innerHTML=info;
  $('insTrack').classList.toggle('active',trackSel);
}
function hideNativeChrome(){
  try{
    const P=window.Capacitor&&window.Capacitor.Plugins;
    if(!P)return;
    if(P.SplashScreen&&P.SplashScreen.hide)P.SplashScreen.hide();
    if(P.StatusBar&&P.StatusBar.hide)P.StatusBar.hide();
  }catch(e){}
}
function bindUI(){
  $('btnSound').addEventListener('click',()=>{
    sfxOn=!sfxOn;
    $('btnSound').textContent=sfxOn?'🔊':'🔇';
    try{localStorage.setItem('fs_sound',sfxOn?'1':'0')}catch(_){}
    if(sfxOn){unlockAudio();playSfx('click',0.7)}
  });
  $('btnFull').addEventListener('click',()=>{
    unlockAudio();playSfx('click',0.6);
    try{
      if(!document.fullscreenElement){
        const r=document.documentElement.requestFullscreen;
        if(r)r.call(document.documentElement);
      }else if(document.exitFullscreen)document.exitFullscreen();
    }catch(e){}
  });
  $('btnZoomIn').addEventListener('click',()=>zoomAt(vw/2,vh/2,1.25));
  $('btnZoomOut').addEventListener('click',()=>zoomAt(vw/2,vh/2,1/1.25));
  $('btnHelp').addEventListener('click',()=>{
    const h=$('help');
    h.classList.toggle('hidden');
    try{localStorage.setItem('fs_help_seen','1')}catch(_){}
  });
  $('helpClose').addEventListener('click',()=>{
    $('help').classList.add('hidden');
    try{localStorage.setItem('fs_help_seen','1')}catch(_){}
  });
  $('insTrack').addEventListener('click',()=>{trackSel=!trackSel;updateInspectCard()});
  $('insClose').addEventListener('click',()=>{selected=null;trackSel=false;updateInspectCard()});
}

/* ---------- main loop ---------- */
let lastT=0,acc=0;
function frame(t){
  requestAnimationFrame(frame);
  if(!lastT){lastT=t;return}
  let dt=(t-lastT)/1000;lastT=t;
  if(dt>0.1)dt=0.1;
  fpsAvg=lerp(fpsAvg,1/Math.max(dt,0.001),0.06);
  quality=fpsAvg<42?0.5:1;
  if(!paused){
    acc+=dt*speed;
    let n=0;
    while(acc>=STEP&&n<10){stepSim(STEP);acc-=STEP;n++}
    if(n>=10)acc=0;
  }
  flushDirty();
  render(dt);
  hudT-=dt;
  if(hudT<=0){hudT=0.25;syncHUD();updateInspectCard()}
  if(trackSel&&selected&&!selected.dead){
    cam.x=lerp(cam.x,selected.x,0.12);cam.y=lerp(cam.y,selected.y,0.12);clampCam();
  }
}
document.addEventListener('visibilitychange',()=>{
  paused=document.hidden;lastT=0;acc=0;
});

/* ---------- boot ---------- */
function init(){
  bakeAntSprites();
  try{if(localStorage.getItem('fs_sound')==='0'){sfxOn=false;$('btnSound').textContent='🔇'}}catch(_){}
  hideNativeChrome();
  resize();
  window.addEventListener('resize',resize);
  window.addEventListener('orientationchange',()=>setTimeout(resize,160));
  genWorld();
  buildToolbar();
  bindInput();
  bindUI();
  setTool('dig');
  let seen=false;
  try{seen=!!localStorage.getItem('fs_help_seen')}catch(_){}
  if(!seen)$('help').classList.remove('hidden');
  requestAnimationFrame(frame);
}
window.addEventListener('error',ev=>{try{toast('⚠ '+(ev.message||'error'))}catch(_){}});
init();

/* ---------- debug / test hooks ---------- */
window.__FS={
  tick(n){for(let i=0;i<(n||1);i++)stepSim(STEP)},
  _dbg:{get water(){return water},waterTick:()=>waterTick(),stepSim:(dt)=>stepSim(dt),antTick(n){for(let i=0;i<n;i++){for(const a of ants){if(a.dead)continue;envMod(a,STEP);applyGravity(a,STEP);}}},get tiles(){return tiles},get weather(){return weather},get groundY(){return groundY},idx:(x,y)=>y*TW+x},
  render(){flushDirty();render(0.016)},
  counts:()=>({ants:ants.length,items:items.length,spiders:spiders.length,brood:brood.length,
    stock:stock|0,gems,gems2:gems,parts:parts.length,beacons:beacons.length,
    workers:ants.filter(a=>a.role===0).length,soldiers:ants.filter(a=>a.role===1).length,
    queens:ants.filter(a=>a.role===2).length,rivals:ants.filter(a=>a.role===3).length}),
  spawn:(role,x,y)=>spawnAnt(role,x,y),
  item:(t,x,y)=>spawnItem(t,x,y),
  dig:(x,y)=>breakTile(x,y,null),
  flood:(x,y)=>floodAt(x,y),
  poison:(x,y)=>poisonAt(x,y),
  spider:(x,y)=>spawnSpider(x,y),
  rivals:(x,y)=>spawnRivalColony(x,y),
  beacon:(t,x,y)=>placeBeacon(x,y,t),
  setSpeed:s=>setSpeed(s),
  setWeather:k=>setWeather(k),
  cmd:(name,x,y)=>runCmd(name,x,y),
  regen:()=>genWorld(),
  clear:()=>clearWorld(),
  ants:()=>ants,
  dayLight:()=>dayLight(),
  tileAt:(x,y)=>tileAt(x,y),
  waterAt:(x,y)=>water[idx(clamp(x|0,0,TW-1),clamp(y|0,0,TH-1))],
  cam,rooms,
  weather:()=>weather,
  setCam:(x,y,z)=>{cam.x=x;cam.y=y;if(z)cam.zoom=z;clampCam()},
  tool:(id,sub)=>{tool=id;if(sub==='worker'||sub==='soldier'||sub==='queen')subAnt=sub;
    if(['berry','sugar','beetle','leaf','gem'].includes(sub))subFood=sub;
    if(['spider','rival','flood','poison'].includes(sub))subHaz=sub;
    if(['dig','gather','attack'].includes(sub))subBeacon=sub;
    if(['dighere','shaft','room','stairs','tree','bloom','fooddrop','quake','lightning','colony'].includes(sub))subCmd=sub;
    applyTap(cam.x,cam.y)}
};