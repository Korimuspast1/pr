/* =====================================================================
   SIMULATION
   ===================================================================== */
const ROLE={worker:0,soldier:1,queen:2,rival:3};
const TNAME=['air','grass','soft soil','dirt','hard dirt','clay','stone','bedrock','root','amber ore'];
let accP=0,accW=0,accM=0,accR=0,treeT=0,beaconT=0,spId=1;

function tileName(t){return TNAME[t]||'?'}
function dropPher(arr,x,y,v){const i=idx(clamp(x|0,0,TW-1),clamp(y|0,0,TH-1));if(arr[i]<v)arr[i]=v}
function dropAlarm(x,y,v){dropPher(alarmP,x,y,v)}
function dropFoodP(x,y,v){dropPher(foodP,x,y,v)}

/* ---------- spawning ---------- */
function spawnAnt(role,x,y){
  x=clamp(x,1,TW-2);y=clamp(y,-20,TH-2);
  if(role!==ROLE.rival&&ants.length>=MAXANTS)return null;
  if(role===ROLE.rival){let c=0;for(const a of ants)if(a.role===3)c++;if(c>=MAXRIVALS)return null}
  const R=typeof role==='string'?ROLE[role]:role;
  const st={0:{hp:20,spd:2.3,digPow:6,dmg:4},1:{hp:46,spd:2.6,digPow:4,dmg:9},
            2:{hp:95,spd:0.9,digPow:3,dmg:0},3:{hp:18,spd:2.0,digPow:5,dmg:5}}[R];
  const a={id:antId++,kind:'ant',role:R,x,y,fx:Math.random()<.5?1:-1,dir:Math.random()*6.28,
    anim:Math.random()*9,bob:0,mod:1,hp:st.hp,maxhp:st.hp,spd:st.spd,digPow:st.digPow,dmg:st.dmg,
    dig:true,hun:Math.random()*30,st:'idle',tx:x,ty:y,task:'Newly spawned',chewing:null,
    carry:null,carryDirt:false,item:null,order:null,rally:null,target:null,home:null,
    layT:8+Math.random()*8,scanT:Math.random()*0.4,digT:0,stuck:0,waitT:0,wpI:-1,
    dgT:0,gT:0,haulToTrash:false,fed:0,dead:false,viaE:0,exN:0,surfT:0,trailT:0,wps:null,wpI:0};
  ants.push(a);return a;
}
function spawnItem(t,x,y){
  // defensive: tolerate accidentally swapped (x,y,type) call order
  if(typeof t!=='string'&&typeof y==='string'){const nt=y,nx=t,ny=x;t=nt;x=nx;y=ny}
  if(items.length>=MAXITEMS)items.shift();
  const it={t,x:clamp(x,1,TW-2),y:clamp(y,-20,TH-2),val:FOODVAL[t]||0,gone:false,gt:0};
  items.push(it);return it;
}
function spawnSpider(x,y){
  const p=grounded(x,y);
  const s={id:spId++,kind:'spider',x:p.x,y:p.y,hp:44,maxhp:44,spd:1.7,dir:0,fx:1,anim:0,mod:1,
    dig:false,digPow:0,dmg:9,st:'wander',tx:p.x,ty:p.y,task:'Wandering the surface',chewing:null,
    scanT:0,stuck:0,dead:false,target:null,hun:0,bob:0};
  spiders.push(s);return s;
}
function rivalCount(){let c=0;for(const a of ants)if(a.role===3&&!a.dead)c++;return c}
function spawnRivalColony(x,y){
  const p=grounded(x,y);let n=0;
  for(let i=0;i<7;i++){
    const a=spawnAnt('rival',p.x+(Math.random()-.5)*3,p.y+(Math.random()-.5)*2);
    if(a){a.home={x:p.x,y:p.y};a.task='Rival colony — hostiles! ⚔';n++}
  }
  if(n)toast('⚔ A rival colony emerges ('+n+' red ants)!');
  else toast('Rival colony limit reached.');
}
function grounded(x,y){
  const cx=clamp(x|0,0,TW-1),sy=groundY[cx];
  let cy=clamp(y|0,0,TH-1);
  if(cy<sy)cy=sy-1;                       // tapped the sky → stand on the ground
  if(SOLID(tileAt(cx,cy))){               // inside solid → nearest air pocket above
    let found=-1;
    for(let yy=cy;yy>Math.max(0,cy-44);yy--)if(tiles[idx(cx,yy)]===T.AIR){found=yy;break}
    cy=found>=0?found:Math.max(0,sy-1);
  }
  return{x:clamp(x,0.6,TW-1.6),y:cy+0.5};
}
function floodAt(wx,wy){
  const cx=clamp(wx|0,1,TW-2),cy=clamp(wy|0,1,TH-2);
  for(let dy=0;dy<3;dy++)for(let dx=-1;dx<=1;dx++){
    const x=cx+dx,y=cy+dy;if(!inB(x,y))continue;const i=idx(x,y);
    if(tiles[i]!==T.BEDROCK){tiles[i]=T.AIR;water[i]=dy===0?7:3;markDirty(x,y)}
  }
  skyDirty=true;recolSurface(cx);lightDirty=true;
  toast('🌊 Water floods in!');
}
function poisonAt(wx,wy){
  pois.push({x:wx,y:wy,r:3.2+Math.random()*1.8,life:16+Math.random()*6});
  toast('☠ Toxic drops seep into the earth…');
}
function placeBeacon(x,y,type){
  if(beacons.length>=6)beacons.shift();
  beacons.push({x,y,type,life:type==='attack'?30:140,done:false});
  lightDirty=true;
  toast(type==='dig'?'📍 Order: DIG HERE — workers report!'
    :type==='gather'?'📍 Order: GATHER HERE — foragers converge!'
    :'📍 Order: ATTACK HERE — soldiers rally!');
}

/* ---------- particles ---------- */
function addParts(x,y,n,col,spd,life){
  for(let i=0;i<n;i++){
    if(parts.length>=MAXPARTS)parts.shift();
    const a=Math.random()*6.28,s=Math.random()*spd;
    parts.push({x,y,vx:Math.cos(a)*s,vy:Math.sin(a)*s-spd*0.4,
      life:life*(0.6+Math.random()*0.6),max:life,col,sz:0.07+Math.random()*0.13,g:5});
  }
}
function updateParts(dt){
  for(let i=parts.length-1;i>=0;i--){const p=parts[i];
    p.life-=dt;
    if(p.life<=0){parts.splice(i,1);continue}
    p.vy+=p.g*dt;p.x+=p.vx*dt;p.y+=p.vy*dt;
    if(p.g>0&&SOLID(tileAt(p.x|0,p.y|0))){p.vy=0;p.vx*=0.5;p.g=0;p.life=Math.min(p.life,0.35)}
  }
}

/* ---------- pheromones ---------- */
function diffusePhero(){
  for(let y=1;y<TH-1;y++){
    const row=y*TW;
    for(let x=1;x<TW-1;x++){
      const i=row+x;
      if(SOLID(tiles[i])){foodP2[i]=foodP[i]*0.99;alarmP2[i]=alarmP[i]*0.99;continue}
      const s=foodP[i],n=(foodP[i-1]+foodP[i+1]+foodP[i-TW]+foodP[i+TW])*0.25;
      let v=(s+(n-s)*0.16)*0.985;foodP2[i]=v<0.25?0:v;
      const s2=alarmP[i],n2=(alarmP[i-1]+alarmP[i+1]+alarmP[i-TW]+alarmP[i+TW])*0.25;
      let v2=(s2+(n2-s2)*0.2)*0.977;alarmP2[i]=v2<0.25?0:v2;
    }
  }
  let t=foodP;foodP=foodP2;foodP2=t;
  t=alarmP;alarmP=alarmP2;alarmP2=t;
  updatePheroCanvas();
}

/* ---------- water & moisture ---------- */
function waterTick(){
  let any=false;
  for(let y=TH-2;y>=0;y--){
    const row=y*TW;
    for(let x=0;x<TW;x++){
      const i=row+x,w=water[i];
      if(w===0)continue;
      if(tiles[i]!==T.AIR){water[i]=0;dirtyW.add(i);any=true;continue}
      let moved=false;
      if(y<TH-1){const b=i+TW;
        if(tiles[b]===T.AIR&&water[b]<8){
          const mv=Math.min(2,w,8-water[b]);water[i]-=mv;water[b]+=mv;
          dirtyW.add(i);dirtyW.add(b);moved=true;any=true;
        }}
      if(!moved&&w>1){
        const l=x>0?i-1:-1,r=x<TW-1?i+1:-1;
        const canL=l>=0&&tiles[l]===T.AIR&&water[l]<w-1;
        const canR=r>=0&&tiles[r]===T.AIR&&water[r]<w-1;
        if(canL||canR){
          if(canL&&(!canR||Math.random()<0.5)){water[l]++;water[i]--;dirtyW.add(i);dirtyW.add(l)}
          else{water[r]++;water[i]--;dirtyW.add(i);dirtyW.add(r)}
          moved=true;any=true;
        }
      }
      if(water[i]===0){dirtyW.add(i);any=true}
    }
  }
  if(any)lightDirty=true;
}
function moistTick(){
  const it=weather.intensity;
  for(let x=0;x<TW;x++){
    const sy=surfaceY[x];
    for(let d=0;d<10;d++){
      const y=sy+d;if(y>=TH)break;const i=idx(x,y);
      if(!SOLID(tiles[i]))break;
      if(it>0.04)moist[i]=Math.min(100,moist[i]+it*5*(1-d/13));
      else if(moist[i]>0)moist[i]=Math.max(0,moist[i]-1.4);
    }
  }
  for(const d of decor){
    if(d.type==='flower'&&!d.bloom){
      const y=clamp(d.y+1,0,TH-1);
      if(moist[idx(d.x,y)]>30){d.bloom=1;markDecor(d)}
    }
  }
}
function weatherUpdate(dt){
  const w=weather;
  w.timer-=dt;
  if(w.timer<=0){
    if(w.state==='clear'){
      if(Math.random()<0.5){
        w.state='rain';w.target=0.4+Math.random()*0.6;w.timer=70+Math.random()*120;
        toast(w.target>0.82?'⛈ A storm rolls in…':'🌧 Rain begins to fall — the soil drinks.');
      }else w.timer=110+Math.random()*200;
    }else{w.state='clear';w.target=0;w.timer=130+Math.random()*220}
  }
  w.intensity+=clamp(w.target-w.intensity,-dt*0.3,dt*0.2);
  w.flash=Math.max(0,w.flash-dt*2.5);
  if(w.intensity>0.75&&Math.random()<dt*0.1)w.flash=1;
  w.wind=0.25+Math.sin(simTime*0.13)*0.2+w.intensity*0.4;
}

/* ---------- movement core ---------- */
function envMod(a,dt){
  let m=1;
  if(a.carry||a.carryDirt)m*=0.85;
  const cx=clamp(a.x|0,0,TW-1),cy=clamp(a.y|0,0,TH-1),i=idx(cx,cy);
  const w=water[i];
  if(w>=5){m*=0.4;a.hp-=(w-4)*0.5*dt;if(Math.random()<dt*3)addParts(a.x,a.y,1,'#6fa0d8',0.8,1)}
  else if(w>=2)m*=0.62;
  if(a.y<groundY[cx]&&weather.intensity>0.04){
    m*=1-0.3*weather.intensity;
    if(a.role===0&&(a.st==='forage'||a.st==='trail'))m*=1-0.12*weather.intensity;
  }
  a.mod=m;
}
function dirScore(a,dx,dy,k){
  const nx=a.x+dx*0.9,ny=a.y+dy*0.9;
  if(nx<0||ny<-24||nx>=TW||ny>=TH)return-9;
  const x=nx|0,y=ny|0,i=idx(x,y),t=tiles[i];
  let s=0;
  if(!SOLID(t))s+=2;else if(a.dig&&HARD[t]<1e8)s+=1.05;else s-=2.4;
  const w=water[i];if(w>=5)s-=1.3;else if(w>=2)s-=0.3;
  if(a.pherF){const f=foodP[i];if(f>1)s+=Math.min(2.2,f*0.012)}
  if(a.pherA){const al=alarmP[i];if(al>1)s+=Math.min(2.6,al*0.014)}
  s+=(Math.random()-0.5)*0.5;
  if(k)s-=Math.abs(k)*0.22;
  if(dy>0.3)s+=0.12;
  return s;
}
function moveTo(a,tx,ty,dt){
  const dx=tx-a.x,dy=ty-a.y,d=Math.sqrt(dx*dx+dy*dy);
  if(d<0.55)return'arrived';
  a.dir=Math.atan2(dy,dx);
  if(Math.abs(dx)>0.05)a.fx=dx>0?1:-1;
  let bestA=null,bs=-1e9;
  for(let k=-2;k<=2;k++){
    const ang=a.dir+k*0.55+(k?(Math.random()-0.5)*0.3:0);
    const s=dirScore(a,Math.cos(ang),Math.sin(ang),k);
    if(s>bs){bs=s;bestA=ang}
  }
  if(bestA===null)return'blocked';
  a.dir=bestA;
  const nx=a.x+Math.cos(bestA)*a.spd*a.mod*dt,ny=a.y+Math.sin(bestA)*a.spd*a.mod*dt;
  const cx=clamp(nx|0,0,TW-1),cy=clamp(ny|0,0,TH-1),tt=tiles[idx(cx,cy)];
  if(!SOLID(tt)){a.x=nx;a.y=ny;a.stuck=0;return'moving'}
  if(a.dig&&HARD[tt]<1e8){
    a.digT+=dt*a.digPow;
    a.chewing=tileName(tt);
    if(a.digT>=HARD[tt]){a.digT=0;a.chewing=null;breakTile(cx,cy,a)}
    return'digging';
  }
  a.chewing=null;
  a.stuck+=dt;
  return'blocked';
}

/* ---------- queries ---------- */
function nearestItem(x,y,r){
  let best=null,bd=r*r;
  for(const it of items){if(it.gone)continue;
    const d=dist2(x,y,it.x,it.y);if(d<bd){bd=d;best=it}}
  return best;
}
function nearestEnemy(x,y,r){
  let best=null,bd=r*r,spider=false;
  for(const s of spiders){if(s.dead)continue;const d=dist2(x,y,s.x,s.y);if(d<bd){bd=d;best=s;spider=true}}
  for(const a of ants){if(a.role!==3||a.dead)continue;const d=dist2(x,y,a.x,a.y);if(d<bd){bd=d;best=a}}
  return best?{ref:best,spider}:null;
}
function nearestHostile(x,y,r,self){
  const myFac=self.role===3?1:0;let best=null,bd=r*r;
  for(const s of spiders){if(s.dead)continue;const d=dist2(x,y,s.x,s.y);if(d<bd){bd=d;best=s}}
  for(const a of ants){if(a===self||a.dead)continue;const fac=a.role===3?1:0;
    if(fac===myFac)continue;const d=dist2(x,y,a.x,a.y);if(d<bd){bd=d;best=a}}
  return best;
}
function pickRoomTile(room){
  const list=room===RSTORE?rooms.storage:room===RNURS?rooms.nursery:room===RTRASH?rooms.trash:null;
  if(list&&list.length)return list[(Math.random()*list.length)|0];
  for(let t=0;t<20;t++){
    const x=clamp((rooms.queen.x+(Math.random()-.5)*16)|0,1,TW-2),
          y=clamp((rooms.queen.y+(Math.random()-.5)*12)|0,1,TH-2);
    if(tiles[idx(x,y)]===T.AIR)return{x,y};
  }
  return{x:rooms.queen.x|0,y:rooms.queen.y|0};
}

/* ---------- combat & death ---------- */
function bite(att,vic,dt){
  vic.hp-=att.dmg*dt;
  dropAlarm(vic.x,vic.y,130);
  if(vic.hp<=0){
    if(vic.kind==='spider')killSpider(vic);
    else killAnt(vic);
  }
}
function killAnt(a){
  if(a.dead)return;a.dead=true;
  dropAlarm(a.x,a.y,250);
  if(a.carry)spawnItem(a.x,a.y,a.carry);
  a.order=null;a.rally=null;
  addParts(a.x,a.y,3,'#8a5a2b',1.4,1);
  if(selected===a){selected=null;trackSel=false;$('inspect').classList.add('hidden')}
  if(a.role===2)toast('👑💀 The queen has died! Spawn a new one with the 🐜 tool.');
}
function killSpider(s){
  if(s.dead)return;s.dead=true;enemyKills++;
  spawnItem(s.x,s.y,'beetle');
  addParts(s.x,s.y,5,'#3a2a1c',2,1.2);
  if(selected===s){selected=null;trackSel=false;$('inspect').classList.add('hidden')}
}
function cullDead(){
  if(ants.some(a=>a.dead))ants=ants.filter(a=>!a.dead);
  if(spiders.some(s=>s.dead))spiders=spiders.filter(s=>!s.dead);
  if(items.some(i=>i.gone))items=items.filter(i=>!i.gone);
}

/* ---------- worker AI ---------- */
function startEat(a){
  a.st='eat';const p=pickRoomTile(RSTORE);
  a.tx=p.x+.5;a.ty=p.y+.5;a.task='Hungry — heading to food stores';a.scanT=0;
}
function handleEat(a,dt){
  if(a.carry){depositFood(a);a.hun=Math.max(0,a.hun-35);a.task='Dropped off lunch, then eating 🍎';}
  const r=moveTo(a,a.tx,a.ty,dt);
  if(r==='arrived'){
    if(stock>0){stock--;a.hun=0;a.task='Eating 🍎';addParts(a.x,a.y-0.3,2,'#c23b4a',1,0.8);a.st='idle';a.scanT=0.8;}
    else{a.hun=72;a.task='Starving! No food in stores…';a.scanT=0.5;a.st='idle';}
  }
}
function depositFood(a){
  if(!a.carry)return;
  if(a.carry==='gem'){gems++;addParts(a.x,a.y,4,'#ffe08a',1.6,1.2);a.task='Gem stashed ✦';}
  else{stock=Math.min(60,stock+(FOODVAL[a.carry]||1));a.task='Deposited '+(a.carry)+' in storage'}
  storedSpr.push({x:a.x,y:a.y,t:a.carry});
  if(storedSpr.length>90)storedSpr.shift();
  a.carry=null;a.pherF=false;a.scanT=0;
}
function depositMound(a){
  const ex=rooms.entrance.x;
  for(let tr=0;tr<6;tr++){
    let x=clamp(ex+((Math.random()*7)|0)-3,1,TW-2);
    if(Math.abs(x-ex)<=1)x=clamp(ex+(x<ex?-2:2),1,TW-2); // keep the entrance hole open
    const gy=groundY[x],ty=surfaceY[x]-1;
    if(ty>gy-17&&ty<gy&&tiles[idx(x,ty)]===T.AIR){
      setTile(x,ty,T.DIRT);moundCount++;
      addParts(x+.5,ty+.5,3,'#7d5836',1.4,1.4);
      a.task='Raising the mound ⛰';
      return true;
    }
  }
  return false;
}
function findDigTarget(cx,cy){
  for(let tr=0;tr<16;tr++){
    const ang=Math.random()*6.28,rr=2+Math.random()*7;
    const x=clamp((cx+Math.cos(ang)*rr)|0,1,TW-2),y=clamp((cy+Math.sin(ang)*rr)|0,1,TH-2);
    for(let dy=-1;dy<=1;dy++)for(let dx=-1;dx<=1;dx++){
      const xx=x+dx,yy=y+dy;
      if(!inB(xx,yy))continue;
      const t2=tiles[idx(xx,yy)];
      if(SOLID(t2)&&t2!==T.BEDROCK){
        for(const[ax,ay]of NB4){
          const axx=xx+ax,ayy=yy+ay;
          if(inB(axx,ayy)&&tiles[idx(axx,ayy)]===T.AIR)return{x:xx,y:yy};
        }
      }
    }
  }
  return null;
}
function routeUp(a){
  const ex=rooms.entrance.x,gy=groundY[ex];
  const qc=rooms.cen.queen||rooms.queen;
  const wps=[];
  if(a.y>qc.y+4)wps.push({x:qc.x,y:qc.y});
  wps.push({x:ex+.5,y:clamp(SURF+20,1,TH-2)});
  wps.push({x:ex+.5,y:gy-1.2});
  return wps;
}
function routeDown(a,dest){
  const ex=rooms.entrance.x,gy=groundY[ex];
  const qc=rooms.cen.queen||rooms.queen;
  const wps=[{x:ex+.5,y:gy-1.2},{x:ex+.5,y:clamp(SURF+20,1,TH-2)}];
  if(dest&&dest.y>qc.y+4)wps.push({x:qc.x,y:qc.y});
  if(dest)wps.push({x:dest.x,y:dest.y});
  return wps;
}
function followRoute(a,dt){
  if(!a.wps||!a.wps.length)return'arrived';
  const wp=a.wps[Math.min(a.wpI,a.wps.length-1)];
  const r=moveTo(a,wp.x,wp.y,dt);
  if(r==='arrived'){
    if(a.wpI<a.wps.length-1)a.wpI++;
    else return'arrived';
  }
  if(a.stuck>3){a.stuck=0;a.wps=null}
  return'moving';
}
function workerDecide(a){
  a.pherF=false;a.pherA=false;
  // sticky states: don't re-target mid-job (prevents oscillation at the entrance)
  if(a.st==='forage'&&a.item&&!a.item.gone)return;
  if(a.st==='return'&&a.carry)return;
  if(a.st==='haul'&&a.carryDirt)return;
  if(a.st==='plant'&&a.carry)return;
  if(a.st==='eat')return;
  if(a.st==='expand')return;
  if(a.st==='surf'&&simTime-a.surfT<55)return;
  if(a.carry){
    if(a.carry==='seed'){
      const cx=clamp(a.x|0,0,TW-1);
      a.st='plant';a.tx=clamp(a.x,1,TW-2);a.ty=groundY[cx]-0.8;
      a.task=a.y<groundY[cx]?'Planting seed 🌱':'Carrying seed up to plant it 🌱';
      return;
    }
    a.st='return';
    const cx=clamp(a.x|0,0,TW-1);
    if(a.y<groundY[cx]+1){ // above ground → route down the entrance shaft first
      a.viaE=1;a.tx=rooms.entrance.x+.5;a.ty=groundY[rooms.entrance.x]-0.8;
      a.task='Bringing food into the nest';
    }else{
      a.viaE=0;const p=pickRoomTile(RSTORE);
      a.tx=p.x+.5;a.ty=p.y+.5;a.task='Hauling '+(a.carry)+' down to storage';
    }
    return;
  }
  if(a.carryDirt){a.st='haul';a.haulToTrash=false;
    a.tx=rooms.entrance.x+.5;a.ty=surfaceY[rooms.entrance.x]-0.6;
    a.task='Hauling dirt up to build the mound';return}
  const e=nearestHostile(a.x,a.y,5,a);
  if(e){a.st='flee';a.fleeT=1.6;a.tx=clamp(a.x+(a.x-e.x)*3,1,TW-2);a.ty=clamp(a.y+(a.y-e.y)*3,-20,TH-2);
    a.task='Fleeing from danger!!';dropAlarm(a.x,a.y,200);return}
  if(a.order&&a.order.type==='dig'){a.st='digorder';a.task='Digging toward the beacon';return}
  if(a.order&&a.order.type==='gather'){a.st='gatherord';a.task='Converging on gather beacon';return}
  if(a.hun>=100){startEat(a);return}
  const it=nearestItem(a.x,a.y,16);
  if(it&&(dayLight()>0.22||Math.random()<0.55)){
    a.st='forage';a.item=it;a.tx=it.x;a.ty=it.y;a.task='Foraging for '+(it.t);return}
  const stockLow=stock<25;
  // organise a surface foray — berries and treats fall above!
  if(dayLight()>0.15&&((stockLow&&Math.random()<0.55)||Math.random()<0.13)){
    a.st='surf';a.surfT=simTime;a.tx=rooms.entrance.x+.5;
    a.ty=groundY[rooms.entrance.x]-0.8;a.task='Foray to the surface 🌤';return}
  // follow strong fresh food trails (leashed: max ~9s per stretch)
  const cx=clamp(a.x|0,0,TW-1),cy=clamp(a.y|0,0,TH-1);
  if(!(a.st==='trail'&&simTime-(a.trailT||0)>9)&&foodP[idx(cx,cy)]>25&&Math.random()<(stockLow?0.3:0.8)){
    if(a.st!=='trail')a.trailT=simTime;
    a.st='trail';a.pherF=true;a.task='Following food pheromones';return}
  // voluntary tunnel expansion
  if(Math.random()<0.07&&stock>4){
    const tgt=findDigTarget(rooms.queen.x,rooms.queen.y+8);
    if(tgt){a.st='expand';a.exN=0;a.tx=tgt.x+.5;a.ty=tgt.y+.5;a.task='Expanding the tunnels ⛏';return}
  }
  if(brood.length&&Math.random()<0.3){
    const b=brood[(Math.random()*brood.length)|0];
    a.st='tend';a.tx=b.x;a.ty=b.y;a.task='Tending the brood 🥚';return}
  a.st='idle';
  a.tx=clamp(rooms.queen.x+(Math.random()-.5)*16,1,TW-2);
  a.ty=clamp(rooms.queen.y+(Math.random()-.5)*12,1,TH-2);
  a.task='Idle wander';
}
function runWorker(a,dt){
  switch(a.st){
    case'forage':{
      if(!a.item||a.item.gone){a.scanT=0;break}
      const r=moveTo(a,a.item.x,a.item.y,dt);
      if(r==='arrived'){
        a.item.gone=true;a.carry=a.item.t;a.item=null;a.scanT=0;
        dropFoodP(a.x,a.y,255);a.pherF=true;
        a.task='Picked up '+(a.carry)+'!';
        addParts(a.x,a.y,2,FOODCOL[a.carry]||'#fff',1.2,0.8);
      }else if(r==='blocked'&&a.stuck>0.9)a.scanT=0;
      break}
    case'return':{
      if(!a.carry){a.st='idle';a.scanT=0.3;a.wps=null;break}
      if(a.viaE===1){ // above ground → route down through the entrance
        if(!a.wps){
          const p=pickRoomTile(RSTORE);
          a.wps=routeDown(a,p?{x:p.x+.5,y:p.y+.5}:null);a.wpI=0;a.viaE=2;
        }
        if(followRoute(a,dt)==='arrived'){a.viaE=0;a.wps=null;depositFood(a)}
      }else{
        if(!a.wps){
          const p=pickRoomTile(RSTORE);
          a.wps=p?[{x:p.x+.5,y:p.y+.5}]:null;a.wpI=0;
        }
        if(!a.wps){depositFood(a);break}
        if(followRoute(a,dt)==='arrived'){a.wps=null;depositFood(a)}
      }
      if(Math.random()<dt*2)dropFoodP(a.x,a.y,110);
      break}
    case'surf':{
      const ex=rooms.entrance.x;
      const cx=clamp(a.x|0,0,TW-1);
      if(a.y>groundY[cx]+1){ // underground → route up through the nest
        if(!a.wps){a.wps=routeUp(a);a.wpI=0}
        followRoute(a,dt);
        a.task='Climbing to the surface ('+(a.wpI+1)+'/'+(a.wps?a.wps.length:1)+')';
      }else{ // above ground: scan the land for treats
        a.wps=null;
        a.gT-=dt;
        if(a.gT<=0){
          a.gT=0.6;
          const it2=nearestItem(a.x,a.y,24);
          if(it2){a.st='forage';a.item=it2;a.scanT=0;a.task='Surface foraging for '+(it2.t);break}
        }
        if(Math.random()<dt*0.9){
          a.tx=clamp(a.x+(Math.random()-.5)*22,2,TW-3);
          a.ty=groundY[clamp(a.tx|0,0,TW-1)]-0.6;
        }
        a.task=a.task&&a.task.indexOf('Surface')===0?a.task:'Patrolling the surface for food';
        moveTo(a,a.tx,a.ty,dt);
        if(simTime-a.surfT>50&&stock>8){a.scanT=0;a.surfT=0}
      }
      break}
    case'expand':{
      const r=moveTo(a,a.tx,a.ty,dt);
      if(r==='arrived'){
        a.exN++;
        if(a.exN>=3+((Math.random()*3)|0)){a.st='idle';a.scanT=0.4;a.exN=0;a.task='Tunnel section complete';}
        else{
          const nt=findDigTarget(a.x,a.y);
          if(nt){a.tx=nt.x+.5;a.ty=nt.y+.5;a.task='Expanding the tunnels ⛏'}
          else{a.st='idle';a.scanT=0.4;a.exN=0}
        }
      }
      break}
    case'plant':{
      const cx=clamp(a.x|0,0,TW-1);
      if(a.y>groundY[cx]+1){
        if(!a.wps){a.wps=routeUp(a);a.wpI=0}
        followRoute(a,dt);
        a.task='Carrying seed up to plant it 🌱';
      }else{
        a.wps=null;
        const r=moveTo(a,a.tx,groundY[cx]-0.8,dt);
        if(r==='arrived'){
          const d={type:Math.random()<0.45?'flower':'tuft',x:cx,y:groundY[cx],s:Math.random(),bloom:0};
          decor.push(d);markDecor(d);
          a.carry=null;a.scanT=0;
          a.task='Planted a seed 🌱';addParts(a.x,a.y-0.4,3,'#7ec850',1.2,1.2);
        }
      }
      break}
    case'haul':{
      if(!a.carryDirt){a.st='idle';a.scanT=0.3;a.wps=null;break}
      const cx=clamp(a.x|0,0,TW-1);
      if(a.haulToTrash){
        if(!a.wps){
          const p=pickRoomTile(RTRASH);
          a.wps=p&&a.y>groundY[cx]+1?routeDown(a,{x:p.x+.5,y:p.y+.5}):[{x:(p?p.x:a.x)+.5,y:(p?p.y:a.y)+.5}];
          a.wpI=0;
        }
        if(followRoute(a,dt)==='arrived'){a.carryDirt=false;a.wps=null;a.scanT=0;a.task='Dumped dirt in the trash pit'}
        else a.task='Hauling dirt to the trash pit';
      }else if(a.y>groundY[cx]+1){
        if(!a.wps){a.wps=routeUp(a);a.wpI=0}
        followRoute(a,dt);
        a.task='Hauling dirt up to build the mound';
      }else{
        a.wps=null;
        const r=moveTo(a,rooms.entrance.x+.5,groundY[rooms.entrance.x]-0.8,dt);
        if(r==='arrived'){
          if(depositMound(a)){a.carryDirt=false;a.scanT=0}
          else{a.haulToTrash=true;a.wps=null;a.task='Mound is full — dirt to the trash'}
        }else a.task='Hauling dirt up to build the mound';
      }
      break}
    case'eat':handleEat(a,dt);break;
    case'tend':{
      let b=null,bd=16;
      for(const br of brood){if(br.st!==1)continue;const d=dist2(a.x,a.y,br.x,br.y);if(d<bd){bd=d;b=br}}
      if(!b){a.scanT=0;break}
      const r=moveTo(a,b.x,b.y,dt);
      if(r==='arrived'){b.t+=5;a.scanT=0;a.task='Fed the larva';addParts(b.x,b.y,2,'#e8d9a0',1,0.7)}
      break}
    case'flee':{
      a.fleeT-=dt;moveTo(a,a.tx,a.ty,dt);
      if(a.fleeT<=0||dist2(a.x,a.y,a.tx,a.ty)<2)a.scanT=0;
      break}
    case'trail':{
      const cx=clamp(a.x|0,1,TW-2),cy=clamp(a.y|0,1,TH-2),i=idx(cx,cy);
      if(foodP[i]<6&&Math.random()<0.12){a.scanT=0;a.pherF=false;break}
      a.pherF=true;
      let bi=-1,bv=foodP[i];
      for(const[dx,dy]of NB4){
        const j=idx(cx+dx,cy+dy),v=foodP[j];
        if(v>bv&&(!SOLID(tiles[j])||a.dig)){bv=v;bi=j}
      }
      if(bi>=0){a.tx=(bi%TW)+.5;a.ty=((bi/TW)|0)+.5;moveTo(a,a.tx,a.ty,dt)}
      else moveTo(a,a.x+(Math.random()-.5)*4,a.y+(Math.random()-.5)*4,dt);
      if(Math.random()<dt*1.6){
        const it=nearestItem(a.x,a.y,4);
        if(it){a.st='forage';a.item=it;a.scanT=0}
      }
      break}
    case'idle':{
      const r=moveTo(a,a.tx,a.ty,dt);
      if(r==='arrived'||a.stuck>1.2)a.scanT=0;
      break}
    case'digorder':{
      const b=a.order;
      if(!b){a.scanT=0;break}
      if(dist2(a.x,a.y,b.x,b.y)>6){moveTo(a,b.x,b.y,dt);break}
      if((a.digCount||0)>=13){b.done=true;a.order=null;a.scanT=0;toast('📍 A fresh chamber is dug!');break}
      a.dgT-=dt;
      if(a.dgT<=0){
        a.dgT=0.3;let found=null;
        for(let t=0;t<8&&!found;t++){
          const ang=Math.random()*6.28,rr=0.8+Math.random()*1.9;
          const x=clamp((b.x+Math.cos(ang)*rr)|0,1,TW-2),y=clamp((b.y+Math.sin(ang)*rr)|0,1,TH-2);
          const tt=tiles[idx(x,y)];
          if(SOLID(tt)&&tt!==T.BEDROCK)found={x,y};
        }
        if(found){a.tx=found.x+.5;a.ty=found.y+.5;a.task='Excavating a chamber…'}
        else a.task='Loose earth — nothing left to dig';
      }
      moveTo(a,a.tx,a.ty,dt);
      break}
    case'gatherord':{
      const b=a.order;
      if(!b){a.scanT=0;break}
      if(dist2(a.x,a.y,b.x,b.y)>9){moveTo(a,b.x,b.y,dt);a.task='Converging on the gather beacon';break}
      a.gT-=dt;
      if(a.gT<=0){
        a.gT=0.8;
        const it=nearestItem(a.x,a.y,14);
        if(it){a.st='forage';a.item=it;a.task='Gathering '+(it.t);break}
        dropFoodP(a.x,a.y,70);
      }
      if(Math.random()<dt*0.9){a.tx=b.x+(Math.random()-.5)*5;a.ty=b.y+(Math.random()-.5)*5}
      moveTo(a,a.tx,a.ty,dt);
      break}
    default:a.scanT=0;
  }
}
function updateWorker(a,dt){
  a.scanT-=dt;
  if(a.scanT<=0){a.scanT=0.3+Math.random()*0.3;workerDecide(a)}
  runWorker(a,dt);
  a.hun+=dt*0.4;
  if(a.hun>=100&&a.st!=='eat'&&a.st!=='flee')startEat(a);
  if(a.hp<a.maxhp&&(a.st==='idle'||a.st==='tend'||a.st==='eat'))a.hp=Math.min(a.maxhp,a.hp+dt*0.7);
}

/* ---------- soldier AI ---------- */
function soldierDecide(a){
  a.pherA=true;
  if(a.rally&&a.rally.life>0&&!a.rally.done){
    a.st='rally';a.tx=a.rally.x;a.ty=a.rally.y;a.task='Answering the attack beacon ⚔';return}
  const e=nearestEnemy(a.x,a.y,16);
  if(e){a.st='attack';a.target=e.ref;a.task='Attacking '+(e.spider?'a spider 🕷':'a rival ant');return}
  const cx=clamp(a.x|0,1,TW-2),cy=clamp(a.y|0,1,TH-2);
  let bv=45,bi=-1;
  const i0=idx(cx,cy);if(alarmP[i0]>bv){bv=alarmP[i0];bi=i0}
  for(const[dx,dy]of NB4){const j=idx(cx+dx,cy+dy);if(alarmP[j]>bv){bv=alarmP[j];bi=j}}
  if(bi>=0){a.st='alarmpos';a.tx=(bi%TW)+.5;a.ty=((bi/TW)|0)+.5;
    a.task='Rushing to alarm pheromones';return}
  const q=rooms.queen;let qe=null;
  for(const s of spiders)if(!s.dead&&dist2(s.x,s.y,q.x,q.y)<100){qe=s;break}
  if(!qe)for(const r of ants)if(r.role===3&&!r.dead&&dist2(r.x,r.y,q.x,q.y)<144){qe=r;break}
  if(qe){a.st='guard';a.tx=q.x+(Math.random()-.5)*5;a.ty=q.y+(Math.random()-.5)*4;
    a.task='Guarding the queen 👑';return}
  if(a.hun>=100){startEat(a);return}
  a.st='patrol';
  const ex=rooms.entrance.x;
  const wps=[
    {x:ex+.5,y:groundY[ex]-0.6},
    {x:ex+.5,y:clamp(SURF+12,1,TH-2)},
    {x:rooms.queen.x,y:rooms.queen.y},
    pickRoomTile(RSTORE),
    {x:clamp(ex+((Math.random()*21)|0)-10,1,TW-2)+.5,y:0}
  ];
  wps[4].y=groundY[clamp(wps[4].x|0,0,TW-1)]-0.6;
  a.wpI=(a.wpI+1)%wps.length;
  a.tx=wps[a.wpI].x;a.ty=wps[a.wpI].y;a.task='Patrolling the colony';
}
function runSoldier(a,dt){
  switch(a.st){
    case'attack':{
      const e=a.target;
      if(!e||e.hp<=0||e.dead){a.scanT=0;break}
      const dx=e.x-a.x,dy=e.y-a.y,d=Math.sqrt(dx*dx+dy*dy);
      if(d<1.0){
        bite(a,e,dt);a.task='Fighting!';
        if(Math.random()<dt*6)addParts((a.x+e.x)/2,(a.y+e.y)/2,1,'#b03a2a',1.4,0.8);
      }else moveTo(a,e.x,e.y,dt);
      break}
    case'alarmpos':{
      const r=moveTo(a,a.tx,a.ty,dt);
      if(r==='arrived')a.scanT=0;
      break}
    case'guard':{
      moveTo(a,a.tx,a.ty,dt);
      if(Math.random()<dt*0.5)a.scanT=0;
      break}
    case'rally':{
      const e=nearestEnemy(a.x,a.y,12);
      if(e){a.st='attack';a.target=e.ref;a.task='Attacking '+(e.spider?'a spider 🕷':'a rival ant');break}
      moveTo(a,a.tx,a.ty,dt);
      break}
    case'patrol':{
      const r=moveTo(a,a.tx,a.ty,dt);
      if(r==='arrived'){a.waitT+=dt;if(a.waitT>1.2+Math.random()*1.5){a.waitT=0;a.scanT=0}}
      else if(a.stuck>1.4)a.scanT=0;
      break}
    case'eat':handleEat(a,dt);break;
    default:a.scanT=0;
  }
}
function updateSoldier(a,dt){
  a.scanT-=dt;
  if(a.scanT<=0){a.scanT=0.45+Math.random()*0.3;soldierDecide(a)}
  runSoldier(a,dt);
  a.hun+=dt*0.38;
  if(a.hun>=100&&a.st!=='eat'&&a.st!=='attack')startEat(a);
  if(a.hp<a.maxhp&&a.st!=='attack')a.hp=Math.min(a.maxhp,a.hp+dt*0.8);
}

/* ---------- queen AI ---------- */
function updateQueen(a,dt){
  a.scanT-=dt;
  if(a.scanT<=0){
    a.scanT=1.3;
    a.tx=clamp(rooms.queen.x+(Math.random()-.5)*5,1,TW-2);
    a.ty=clamp(rooms.queen.y+(Math.random()-.5)*3.5,1,TH-2);
    a.task='Ruling the colony 👑';
  }
  a.layT-=dt;
  if(a.layT<=0){
    a.layT=19+Math.random()*13;
    if(stock>=12&&ants.length+brood.length<MAXANTS){
      stock-=3;
      const p=pickRoomTile(RNURS);
      brood.push({x:p.x+.5,y:p.y+.5,st:0,t:0});
      a.task='Laid an egg 🥚';
      addParts(p.x+.5,p.y+.5,2,'#f0ead8',1,0.9);
    }
  }
  moveTo(a,a.tx,a.ty,dt*0.75);
}

/* ---------- rival AI ---------- */
function updateRival(a,dt){
  a.scanT-=dt;
  if(a.scanT<=0){
    a.scanT=0.4+Math.random()*0.3;
    if(a.carry){a.st='rreturn';a.tx=a.home.x;a.ty=a.home.y;a.task='Returning loot to the rival nest'}
    else if(Math.random()<0.35||a.fed>2){
      a.st='raid';a.tx=rooms.queen.x+(Math.random()-.5)*6;a.ty=rooms.queen.y+(Math.random()-.5)*4;
      a.task='Raiding the colony!! ⚔';
    }else{
      const it=nearestItem(a.x,a.y,20);
      if(it){a.st='rforage';a.item=it;a.task='Rival foraging'}
      else{a.st='rwander';a.tx=clamp(a.home.x+(Math.random()-.5)*34,1,TW-2);
        a.ty=clamp(a.home.y+(Math.random()-.5)*12,-20,TH-2);a.task='Rival patrol'}
    }
  }
  switch(a.st){
    case'rforage':{
      if(!a.item||a.item.gone){a.scanT=0;break}
      const r=moveTo(a,a.item.x,a.item.y,dt);
      if(r==='arrived'){a.item.gone=true;a.carry=a.item.t;a.item=null;a.scanT=0}
      break}
    case'rreturn':{
      const r=moveTo(a,a.tx,a.ty,dt);
      if(r==='arrived'){a.carry=null;a.fed++;a.scanT=0}
      break}
    case'raid':{
      moveTo(a,a.tx,a.ty,dt);
      if(dist2(a.x,a.y,a.tx,a.ty)<3){a.tx=rooms.queen.x+(Math.random()-.5)*7;a.ty=rooms.queen.y+(Math.random()-.5)*5}
      break}
    default:{
      const r=moveTo(a,a.tx,a.ty,dt);
      if(r==='arrived'||a.stuck>1.2)a.scanT=0;
    }
  }
  // opportunistic biting
  const v=nearestHostile(a.x,a.y,1.3,a);
  if(v&&dist2(a.x,a.y,v.x,v.y)<1.4)bite(a,v,dt);
  if(a.hp<=0)killAnt(a);
}

/* ---------- spider AI ---------- */
function updateSpider(s,dt){
  s.scanT-=dt;s.anim+=dt*s.spd;
  if(s.scanT<=0){
    s.scanT=0.6;
    if(s.st==='hunt'){
      if(!s.target||s.target.dead||s.target.hp<=0){s.st='wander';s.scanT=0}
    }
    if(s.st!=='hunt'){
      let best=null,bd=42;
      for(const a of ants){if(a.role===3||a.dead)continue;
        const d=dist2(s.x,s.y,a.x,a.y);if(d<bd){bd=d;best=a}}
      if(best){s.st='hunt';s.target=best;s.task='Hunting ants 🕷';s.scanT=0.4}
      else if(Math.abs(s.x-rooms.entrance.x)<3&&Math.random()<0.3){
        s.st='descend';s.tx=rooms.entrance.x+.5;s.ty=SURF+18;s.task='Creeping down the nest entrance';
      }else{
        s.tx=clamp(s.x+(Math.random()-.5)*38,2,TW-3);
        s.ty=groundY[clamp(s.tx|0,0,TW-1)]-0.6;
        s.st='wander';s.task='Wandering the surface';
      }
    }
  }
  if(s.st==='hunt'&&s.target&&!s.target.dead){
    const d=Math.hypot(s.target.x-s.x,s.target.y-s.y);
    if(d<0.95){
      s.target.hp-=9*dt;dropAlarm(s.target.x,s.target.y,160);
      s.task='Biting!';
      if(Math.random()<dt*5)addParts((s.x+s.target.x)/2,(s.y+s.target.y)/2,1,'#6e2a2a',1.2,0.7);
      if(s.target.hp<=0)killAnt(s.target);
    }else moveTo(s,s.target.x,s.target.y,dt);
  }else if(s.st==='descend'){
    const r=moveTo(s,s.tx,s.ty,dt);
    if(r==='arrived'||s.stuck>1.5){s.st='wander';s.scanT=0}
  }else{
    const cx=clamp(s.tx|0,0,TW-1);
    moveTo(s,s.tx,groundY[cx]-0.6,dt);
    if(s.stuck>1){s.scanT=0}
  }
  if(s.hp<=0)killSpider(s);
}

/* ---------- brood / items / beacons / poison / trees ---------- */
function updateBrood(dt){
  for(let i=brood.length-1;i>=0;i--){
    const b=brood[i];
    if(b.st===0){b.t+=dt;if(b.t>15){b.st=1;b.t=0}}
    else if(b.st===1){
      if(stock>=0.04){stock-=0.035*dt;b.t+=dt}
      else b.t+=dt*0.12;
      if(b.t>20){b.st=2;b.t=0}
    }else{
      b.t+=dt;
      if(b.t>11){
        brood.splice(i,1);
        const threatened=spiders.length>0||rivalCount()>0;
        const role=(threatened&&Math.random()<0.55)||(Math.random()<0.28)?'soldier':'worker';
        const na=spawnAnt(role,b.x,b.y);
        if(na){na.task='Newly hatched! 🎉';addParts(b.x,b.y,3,'#f0ead8',1.2,1)}
      }
    }
  }
}
function plantAt(x,y){
  const cx=clamp(x|0,0,TW-1),sy=groundY[cx];
  const d={type:Math.random()<0.4?'flower':'tuft',x:cx,y:sy,s:Math.random(),
    bloom:Math.random()<0.25?1:0};
  decor.push(d);markDecor(d);
}
function updateItems(dt){
  for(const it of items){
    if(it.gone)continue;
    if(it.t==='seed'){
      const cx=clamp(it.x|0,0,TW-1);
      if(it.y<groundY[cx]+0.6){
        it.gt+=dt;
        const m=moist[idx(cx,clamp(groundY[cx]+1,0,TH-1))];
        if(it.gt>14&&m>22){it.gone=true;plantAt(it.x,it.y)}
      }
    }
  }
}
function updatePoison(dt){
  for(let i=pois.length-1;i>=0;i--){
    const p=pois[i];p.life-=dt;
    if(p.life<=0){pois.splice(i,1);continue}
    if(Math.random()<dt*9)addParts(p.x+(Math.random()-.5)*p.r*1.5,p.y+(Math.random()-.5)*p.r*1.5,1,'#7ec850',0.7,1.8);
    const r2=p.r*p.r;
    for(const a of ants){if(a.dead)continue;
      if(dist2(a.x,a.y,p.x,p.y)<r2){a.hp-=3.4*dt;a.task='Poisoned!! ☠';if(a.hp<=0)killAnt(a)}}
    for(const s of spiders){if(s.dead)continue;
      if(dist2(s.x,s.y,p.x,p.y)<r2){s.hp-=3.4*dt;if(s.hp<=0)killSpider(s)}}
    for(const it of items){if(!it.gone&&dist2(it.x,it.y,p.x,p.y)<r2&&Math.random()<dt*0.3)it.gone=true}
    for(const d of decor.slice()){
      if(d.type!=='tree'&&dist2(d.x,d.y-1,p.x,p.y)<(p.r+1)*(p.r+1))killDecor(d);
    }
  }
}
function updateBeacons(dt){
  beaconT-=dt;if(beaconT>0)return;beaconT=1;
  for(let i=beacons.length-1;i>=0;i--){
    const b=beacons[i];
    b.life-=1;
    if(b.life<=0||b.done){beacons.splice(i,1);lightDirty=true;continue}
    if(b.type==='dig'){
      let air=0;
      for(let dy=-3;dy<=3;dy++)for(let dx=-3;dx<=3;dx++){
        const x=(b.x+dx)|0,y=(b.y+dy)|0;
        if(inB(x,y)&&dx*dx+dy*dy<=12&&tiles[idx(x,y)]===T.AIR)air++;
      }
      if(air>=7){b.done=true;toast('📍 Chamber excavated!');continue}
      let n=0;
      for(const a of ants)if(a.role===0&&!a.carry&&!a.carryDirt&&!a.order&&dist2(a.x,a.y,b.x,b.y)<1600){
        a.order=b;a.st='digorder';a.tx=b.x;a.ty=b.y;a.scanT=0;a.digCount=0;a.task='Digging toward the beacon';n++;
        if(n>=5)break;
      }
    }else if(b.type==='gather'){
      let n=0;
      for(const a of ants)if(a.role===0&&!a.carry&&!a.carryDirt&&!a.order&&dist2(a.x,a.y,b.x,b.y)<2500){
        a.order=b;a.st='gatherord';a.scanT=0;n++;if(n>=6)break;
      }
    }else{
      let n=0;
      for(const a of ants)if(a.role===1&&!a.dead&&!a.rally&&dist2(a.x,a.y,b.x,b.y)<3600){
        a.rally=b;n++;if(n>=6)break;
      }
    }
  }
  for(const a of ants){
    if(a.order&&!beacons.includes(a.order)){a.order=null;a.scanT=0}
    if(a.rally&&!beacons.includes(a.rally))a.rally=null;
  }
}
function updateTrees(dt){
  treeT-=dt;if(treeT>0)return;treeT=1.1;
  for(const t of trees){
    if(t.berries>0&&Math.random()<0.1){
      t.berries--;
      const bx=clamp(t.x+((Math.random()*7)|0)-3,1,TW-2);
      spawnItem(Math.random()<0.82?'berry':'seed',bx+.5,groundY[bx]-0.4);
      if(t.deco)markDecor(t.deco);
    }
    // berries slowly regrow — the forest is renewable
    if(t.berries<t.maxB&&Math.random()<0.09){t.berries++;if(t.deco)markDecor(t.deco)}
  }
}

/* ---------- master step ---------- */
function stepSim(dt){
  simTime+=dt;
  timeOfDay+=dt/DAYLEN;
  if(timeOfDay>=1){timeOfDay-=1;dayCount++}
  weatherUpdate(dt);
  lightTimer+=dt;
  accP+=dt;if(accP>=0.125){accP=0;diffusePhero()}
  accW+=dt;if(accW>=0.125){accW=0;waterTick()}
  accM+=dt;if(accM>=0.5){accM=0;moistTick()}
  accR+=dt;
  if(roomsDirty&&accR>0.5){accR=0;rebuildRooms();lightDirty=true}
  if(skyDirty&&frameN%8===0){computeSkyLight();lightDirty=true}
  frameN++;
  for(const a of ants){
    if(a.dead)continue;
    a.anim+=dt*2;
    envMod(a,dt);
    if(a.role===0)updateWorker(a,dt);
    else if(a.role===1)updateSoldier(a,dt);
    else if(a.role===2)updateQueen(a,dt);
    else updateRival(a,dt);
    if(a.hp<=0&&!a.dead)killAnt(a);
  }
  for(const s of spiders)if(!s.dead)updateSpider(s,dt);
  cullDead();
  updateBrood(dt);
  updateItems(dt);
  updatePoison(dt);
  updateBeacons(dt);
  updateTrees(dt);
  updateParts(dt);
}

/* ---------- world-level resets ---------- */
function clearWorld(){
  for(let i=0;i<TW*TH;i++)if(water[i]>0)dirtyW.add(i);
  water.fill(0);
  ants=[];items=[];spiders=[];brood=[];parts=[];beacons=[];pois=[];storedSpr=[];
  stock=0;gems=0;moundCount=0;selected=null;trackSel=false;
  foodP.fill(0);alarmP.fill(0);
  $('inspect').classList.add('hidden');
  updatePheroCanvas();
  toast('🧹 World cleared — the land is bare. Spawn life with the tools!');
}