"use strict";
/* =====================================================================
   FORMICARIUM SANDBOX — single-file god-mode ant colony ecosystem
   Pixel-art cross-section sim: procedural world, pheromone AI, weather,
   day/night, touch tools. No external assets. 60fps-friendly canvas.
   ===================================================================== */

/* ---------- tiny helpers ---------- */
const clamp=(v,a,b)=>v<a?a:v>b?b:v;
const lerp=(a,b,t)=>a+(b-a)*t;
const dist2=(ax,ay,bx,by)=>{const dx=ax-bx,dy=ay-by;return dx*dx+dy*dy};
const $=id=>document.getElementById(id);
function mulberry32(a){return function(){a|=0;a=a+0x6D2B79F5|0;let t=Math.imul(a^a>>>15,1|a);t=t+Math.imul(t^t>>>7,61|t)^t;return((t^t>>>14)>>>0)/4294967296}}
function hash2(x,y,s){let h=Math.imul(x|0,374761393)+Math.imul(y|0,668265263)+Math.imul(s|0,1442695041);h=Math.imul(h^h>>>13,1274126177);return((h^h>>>16)>>>0)/4294967296}
let SEED=1337, rng=mulberry32(SEED);
function vnoise1(x){const xi=Math.floor(x),xf=x-xi,u=xf*xf*(3-2*xf);
  const a=hash2(xi,0,SEED),b=hash2(xi+1,0,SEED);return a+(b-a)*u}
function vnoise2(x,y){const xi=Math.floor(x),yi=Math.floor(y),xf=x-xi,yf=y-yi;
  const u=xf*xf*(3-2*xf),v=yf*yf*(3-2*yf);
  const a=hash2(xi,yi,SEED),b=hash2(xi+1,yi,SEED),c=hash2(xi,yi+1,SEED),d=hash2(xi+1,yi+1,SEED);
  return a+(b-a)*u+(c-a)*v+(a-b-c+d)*u*v}
function fbm2(x,y,oct){let s=0,amp=.5,f=1;for(let i=0;i<oct;i++){s+=amp*vnoise2(x*f,y*f);f*=2;amp*=.5}return s}

/* ---------- world constants ---------- */
const TW=200, TH=280, SURF=70, STEP=1/60, TPU=2; // texels per tile on baked canvases
const T={AIR:0,GRASS:1,SOIL:2,DIRT:3,HARD:4,CLAY:5,STONE:6,BEDROCK:7,ROOT:8,ORE:9};
const HARD=[0,4,6,8,14,26,55,1e9,5,40];
const SOLID=t=>t!==T.AIR;
const RTUN=1,RSTORE=2,RNURS=3,RTRASH=4,RQUEEN=5;
const MAXANTS=240, MAXITEMS=220, MAXPARTS=420, MAXSPIDERS=8, MAXRIVALS=24;
const DAYLEN=200; // seconds per day at 1x

const SHADE=[null,
  ['#55803a','#47692f','#5f8c42'],           // GRASS
  ['#6b4a2e','#61422a','#755233'],           // SOIL
  ['#7d5836','#71502f','#8a6240'],           // DIRT
  ['#7c5638','#6f4c31','#8a5f3d'],           // HARD
  ['#a2643f','#96593a','#b06f47'],           // CLAY
  ['#70707a','#65656e','#7e7e89'],           // STONE
  ['#34343c','#2b2b32','#3e3e47'],           // BEDROCK
  ['#5d452a','#513b23','#6d5232'],           // ROOT
  ['#70707a','#65656e','#e0a83c']];          // ORE (stone + gold sparkle)
const CAVE_TOP=[43,31,21], CAVE_BOT=[18,14,10];
const TILECOL=[null,'#55803a','#6b4a2e','#7d5836','#7c5638','#a2643f','#70707a','#34343c','#5d452a','#d9a441'];
const FOODVAL={berry:2,sugar:1,beetle:5,leaf:1,seed:0,gem:0};
const FOODCOL={berry:'#c23b4a',sugar:'#ece5d2',beetle:'#4a3524',leaf:'#5f9a43',seed:'#b09a5a',gem:'#e6b23e'};

/* ---------- world state ---------- */
let tiles=new Uint8Array(TW*TH);
let roomG=new Uint8Array(TW*TH);
let water=new Float32Array(TW*TH);
let moist=new Uint8Array(TW*TH);
let foodP=new Float32Array(TW*TH), foodP2=new Float32Array(TW*TH);
let alarmP=new Float32Array(TW*TH), alarmP2=new Float32Array(TW*TH);
let skyD=new Uint8Array(TW*TH);
let surfaceY=new Int16Array(TW);
let groundY=new Int16Array(TW);   // natural surface height (never changes)
let seedGrid=[];                 // buried seed positions (item spawns)
let trees=[];                    // {x,y,h,r,berries,seed}
let decor=[];                    // {type,x,y,...} baked on decorCv
let rooms={queen:{x:TW/2,y:SURF+24},entrance:{x:TW/2,y:SURF},storage:[],nursery:[],trash:[],cen:{queen:{x:TW/2,y:SURF+24},storage:null,nursery:null,trash:null}};
let roomsDirty=false;

let ants=[],items=[],spiders=[],brood=[],parts=[],beacons=[],pois=[],storedSpr=[];
let stock=12,gems=0,simTime=0,timeOfDay=.3,dayCount=1,enemyKills=0;
let speed=1,paused=false;
let weather={intensity:0,target:0,wind:.3,flash:0,timer:60,state:'clear'};
let cam={x:TW/2,y:SURF+14,zoom:1};
let selected=null,trackSel=false;
let antId=1,firstGem=false,moundCount=0;

/* ---------- canvases ---------- */
const cv=$('game'),ctx=cv.getContext('2d');
let vw=0,vh=0,dpr=1,ts=10;
const solidCv=document.createElement('canvas');solidCv.width=TW*TPU;solidCv.height=TH*TPU;
const solidCtx=solidCv.getContext('2d');
const waterCv=document.createElement('canvas');waterCv.width=TW*TPU;waterCv.height=TH*TPU;
const waterCtx=waterCv.getContext('2d');
const decorCv=document.createElement('canvas');decorCv.width=TW*TPU;decorCv.height=TH*TPU;
const decorCtx=decorCv.getContext('2d');
const lightCv=document.createElement('canvas');lightCv.width=TW;lightCv.height=TH;
const lightCtx=lightCv.getContext('2d');
const pheroCv=document.createElement('canvas');pheroCv.width=TW;pheroCv.height=TH;
const pheroCtx=pheroCv.getContext('2d');
let lightImg=lightCtx.createImageData(TW,TH),pheroImg=pheroCtx.createImageData(TW,TH);
const dirtyS=new Set(),dirtyW=new Set();
let skyDirty=true,lightDirty=true,frameN=0,quality=1,fpsAvg=60;

const idx=(x,y)=>y*TW+x;
const inB=(x,y)=>x>=0&&y>=0&&x<TW&&y<TH;
function tileAt(x,y){return inB(x,y)?tiles[idx(x,y)]:T.BEDROCK}
function col(x){return clamp(x|0,0,TW-1)}

/* ---------- tile mutation ---------- */
function markDirty(x,y){if(!inB(x,y))return;const i=idx(x,y);dirtyS.add(i);if(water[i]>0||tiles[i]===T.AIR)dirtyW.add(i)}
function setTile(x,y,t){if(!inB(x,y))return;tiles[idx(x,y)]=t;markDirty(x,y);skyDirty=true;
  if(y<=surfaceY[x]+1||t===T.AIR)recolSurface(x)}
function recolSurface(x){x=clamp(x,0,TW-1);let y=0;while(y<TH&&!SOLID(tiles[idx(x,y)]))y++;surfaceY[x]=y}
function recomputeAllSurface(){for(let x=0;x<TW;x++)recolSurface(x)}

function breakTile(x,y,by){ // by = ant or null (player)
  if(!inB(x,y))return;const i=idx(x,y),t=tiles[i];
  if(t===T.AIR||t===T.BEDROCK)return;
  tiles[i]=T.AIR;markDirty(x,y);skyDirty=true;recolSurface(x);
  addParts(x+.5,y+.5,3,TILECOL[t]||'#6b4a2e',1.6,2.2);
  playSfx('dig',by?0.5:0.24,0.85+Math.random()*0.35);
  // emergent loot
  if(t===T.ORE){spawnItem(x+.5,y+.5,'gem');
    if(!firstGem){firstGem=true;toast('💎 Amber found deep underground! Haul it to storage.')}}
  else if((t===T.SOIL||t===T.DIRT)&&Math.random()<.05)spawnItem(x+.5,y+.5,'seed');
  else if(t===T.ROOT&&Math.random()<.25)spawnItem(x+.5,y+.5,'leaf');
  // room expansion: newly dug tile next to a used room gets absorbed
  if(roomG[i]===0){
    for(const[dx0,dy0]of NB4){
      const nx=x+dx0,ny=y+dy0;if(!inB(nx,ny))continue;const j=idx(nx,ny);
      if(roomG[j]===RSTORE&&(stock>34||Math.random()<.35)){roomG[i]=RSTORE;roomsDirty=true;break}
      if(roomG[j]===RNURS&&(brood.length>10||Math.random()<.3)){roomG[i]=RNURS;roomsDirty=true;break}
    }
  }
  if(by&&by.digCount!==undefined)by.digCount++;
  // digging workers sometimes shoulder dirt up to the surface (mound building)
  if(by&&by.role===0&&!by.carry&&!by.carryDirt&&Math.random()<.33)by.carryDirt=true;
  if(by&&by.st==='digorder')by.task='Digging toward the beacon…';
}
const NB4=[[1,0],[-1,0],[0,1],[0,-1]];

/* ---------- generation ---------- */
function genWorld(){
  SEED=(Math.random()*1e9)|0;rng=mulberry32(SEED);
  tiles.fill(T.AIR);roomG.fill(0);water.fill(0);moist.fill(0);
  foodP.fill(0);alarmP.fill(0);foodP2.fill(0);alarmP2.fill(0);
  ants=[];items=[];spiders=[];brood=[];parts=[];beacons=[];pois=[];storedSpr=[];trees=[];decor=[];seedGrid=[];
  stock=12;gems=0;enemyKills=0;simTime=0;timeOfDay=.28;dayCount=1;firstGem=false;moundCount=0;
  weather={intensity:0,target:0,wind:.3,flash:0,timer:80+rng()*120,state:'clear'};
  selected=null;trackSel=false;

  // heightmap
  const hs=new Int16Array(TW);
  for(let x=0;x<TW;x++){
    hs[x]=Math.round(SURF+(vnoise1(x*.03)-.5)*11+(vnoise1(x*.11)-.5)*4);
    hs[x]=clamp(hs[x],SURF-9,SURF+12);
  }
  groundY.set(hs);
  // strata with noisy boundaries
  for(let x=0;x<TW;x++){const h=hs[x];
    for(let y=h;y<TH;y++){const d=y-h;let t;
      const jitter=(vnoise2(x*.15,y*.15)-.5)*7;
      if(d<2)t=T.GRASS;
      else if(d<11+jitter)t=T.SOIL;
      else if(d<42+jitter)t=T.HARD;
      else if(d<84+jitter*1.6)t=T.CLAY;
      else t=T.STONE;
      if(y>=TH-2)t=T.BEDROCK;
      tiles[idx(x,y)]=t;
    }
  }
  // stone caves (random-walk blobs)
  for(let c=0;c<14;c++){let cx=(rng()*TW)|0,cy=SURF+95+(rng()*150|0);
    for(let s=0;s<26+rng()*30;s++){
      for(let dy=-1;dy<=1;dy++)for(let dx=-1;dx<=1;dx++){
        const x=cx+dx,y=cy+dy;if(inB(x,y)&&tiles[idx(x,y)]===T.STONE&&rng()<.7)tiles[idx(x,y)]=T.AIR;}
      cx+= (rng()*3|0)-1;cy+= rng()<.5?1:-1;cx=clamp(cx,1,TW-2);cy=clamp(cy,SURF+80,TH-4);
    }}
  // water pockets (sealed in clay/stone)
  for(let p=0;p<9;p++){const cx=4+(rng()*(TW-8))|0,cy=SURF+60+(rng()*170|0),r=1.6+rng()*1.8;
    for(let dy=-4;dy<=4;dy++)for(let dx=-4;dx<=4;dx++){
      const x=cx+dx,y=cy+dy;if(!inB(x,y))continue;const i=idx(x,y);
      if(dx*dx+dy*dy<=r*r&&(tiles[i]===T.CLAY||tiles[i]===T.STONE||tiles[i]===T.HARD)){
        if(rng()<.75){tiles[i]=T.AIR;water[i]=4+(rng()*2|0);}}}
  }
  // ore veins in stone + guaranteed treasure clusters
  for(let y=SURF+50;y<TH-2;y++)for(let x=1;x<TW-1;x++){const i=idx(x,y);
    if(tiles[i]===T.STONE&&fbm2(x*.085,y*.085,3)>.68)tiles[i]=T.ORE;}
  for(let g=0;g<3;g++){const cx=8+(rng()*(TW-16))|0,cy=SURF+100+(rng()*140|0);
    for(let dy=0;dy<2;dy++)for(let dx=0;dx<2;dx++){const x=cx+dx,y=cy+dy;
      if(inB(x,y)&&tiles[idx(x,y)]!==T.BEDROCK)tiles[idx(x,y)]=T.ORE;}}
  recomputeAllSurface();

  // surface foliage
  let x=2;
  while(x<TW-2){
    const gx=x,gy=surfaceY[gx];if(tiles[idx(gx,gy)]!==T.GRASS){x++;continue}
    const forest=vnoise1(gx*.05+40);
    if(forest>.55&&rng()<.6){makeTree(gx,gy);x+=2+(rng()*4|0);continue}
    const r=rng();
    if(r<.16)decor.push({type:'bush',x:gx,y:gy,s:rng()});
    else if(r<.34)decor.push({type:'flower',x:gx,y:gy,s:rng(),bloom:rng()<.5?1:0});
    else if(r<.72)decor.push({type:'tuft',x:gx,y:gy,s:rng()});
    x++;
  }
  // roots under trees + buried seeds
  for(const t of trees){
    let rx=t.x,ry=t.y+1;const depth=6+(rng()*9|0);
    for(let d=0;d<depth;d++){
      if(inB(rx,ry)&&SOLID(tiles[idx(rx,ry)])&&tiles[idx(rx,ry)]!==T.BEDROCK){
        tiles[idx(rx,ry)]=T.ROOT;
        if(rng()<.3&&inB(rx+1,ry)&&SOLID(tiles[idx(rx+1,ry)]))tiles[idx(rx+1,ry)]=T.ROOT;
      }
      ry++;rx+=rng()<.5?1:rng()<.5?-1:0;rx=clamp(rx,1,TW-2);
    }
    for(let s=0;s<3;s++){const sx=clamp(t.x+((rng()*7)|0)-3,1,TW-2),sy=surfaceY[sx]+2+(rng()*8|0);
      if(inB(sx,sy))seedGrid.push([sx,sy]);}
  }
  // a few surface treats
  for(let s=0;s<10;s++){const sx=2+(rng()*(TW-4))|0;spawnItem(rng()<.6?'berry':'leaf',sx+.5,groundY[sx]-.4)}
  for(let s=0;s<3;s++){const sx=2+(rng()*(TW-4))|0;spawnItem('beetle',sx+.5,groundY[sx]-.4)}

  buildNest();
  recomputeAllSurface();
  rebuildRooms();
  bakeAll();bakeDecorAll();
  skyDirty=true;lightDirty=true;
  spawnInitialColony();
  cam.x=rooms.entrance.x;cam.y=groundY[rooms.entrance.x]+12;cam.zoom=1;
}

function makeTree(x,y){
  const t={x,y,h:6+(rng()*6|0),r:2.6+rng()*2,berries:3+(rng()*6|0),s:rng()};t.maxB=t.berries;
  const d={type:'tree',x,y,ref:t,s:t.s};
  t.deco=d;trees.push(t);
  decor.push(d);
}

/* ---------- nest ---------- */
function buildNest(){
  // flattest column near the middle = entrance
  let ex=TW>>1,best=1e9;
  for(let x=(TW>>1)-14;x<(TW>>1)+14;x++){
    let v=0;for(let d=-4;d<=4;d++)v+=Math.abs(surfaceY[clamp(x+d,0,TW-1)]-surfaceY[x]);
    if(v<best){best=v;ex=x}
  }
  rooms.entrance={x:ex,y:surfaceY[ex]};
  const top=surfaceY[ex]-1,d0=SURF+22;
  carveV(ex,top,d0,1); // entrance shaft
  const queenC={x:ex-8,y:d0+4},nursC={x:ex+8,y:d0+3},storeC={x:ex-2,y:d0+11},trashC={x:ex+11,y:d0+9};
  carveEllipse(queenC.x,queenC.y,4.2,3,RQUEEN);
  carveEllipse(nursC.x,nursC.y,4,2.6,RNURS);
  carveEllipse(storeC.x,storeC.y,4.6,3,RSTORE);
  carveEllipse(trashC.x,trashC.y,2.4,2,RTRASH);
  carveTunnel(ex,d0,queenC.x,queenC.y);
  carveTunnel(ex,d0,nursC.x,nursC.y);
  carveTunnel(queenC.x,queenC.y+2,storeC.x,storeC.y-2);
  carveTunnel(storeC.x,storeC.y-2,trashC.x,trashC.y+1);
  rooms.queen={x:queenC.x,y:queenC.y};
  rebuildRooms(); // so pre-placement can find room tiles
  // pre-place food in storage
  for(let f=0;f<9;f++){const p=randRoomTile(RSTORE);if(p)spawnItem(f<6?'berry':(f<8?'sugar':'beetle'),p.x+.5,p.y+.6)}
  for(let b=0;b<3;b++){const p=randRoomTile(RNURS);if(p)brood.push({x:p.x+.5,y:p.y+.5,st:0,t:0})}
}
function carveV(x,y0,y1,r){for(let y=y0;y<=y1;y++)carveDisc(x,y,r)}
function carveDisc(cx,cy,r){for(let dy=-4;dy<=4;dy++)for(let dx=-4;dx<=4;dx++){
  if(dx*dx+dy*dy<=r*r){const x=(cx+dx)|0,y=(cy+dy)|0;if(inB(x,y)&&tiles[idx(x,y)]!==T.BEDROCK){tiles[idx(x,y)]=T.AIR;water[idx(x,y)]=0;}}}}
function carveEllipse(cx,cy,rx,ry,room){
  for(let dy=-5;dy<=5;dy++)for(let dx=-6;dx<=6;dx++){
    const v=(dx/rx)**2+(dy/ry)**2;if(v<=1){const x=(cx+dx)|0,y=(cy+dy)|0;
      if(inB(x,y)&&tiles[idx(x,y)]!==T.BEDROCK){tiles[idx(x,y)]=T.AIR;water[idx(x,y)]=0;if(room)roomG[idx(x,y)]=room;}}}
}
function carveTunnel(x0,y0,x1,y1){
  const steps=Math.max(Math.abs(x1-x0),Math.abs(y1-y0))*2+2;
  for(let s=0;s<=steps;s++){const t=s/steps;
    carveDisc(lerp(x0,x1,t)+(rng()-.5),lerp(y0,y1,t)+(rng()-.5),1.15);}
}
function randRoomTile(room){
  const list=room===RSTORE?rooms.storage:room===RNURS?rooms.nursery:room===RTRASH?rooms.trash:null;
  if(list&&list.length){
    for(let i=0;i<12;i++){
      const p=list[(Math.random()*list.length)|0];
      if(tiles[idx(p.x,p.y)]===T.AIR)return p;
    }
    return list[(Math.random()*list.length)|0];
  }
  let tries=24;while(tries--){
    const x=(rng()*TW)|0,y=(rng()*TH)|0;
    if(roomG[idx(x,y)]===room&&tiles[idx(x,y)]===T.AIR)return{x,y};
  }return null;
}
function centerOf(list){
  if(!list.length)return null;let x=0,y=0;
  for(const p of list){x+=p.x;y+=p.y}
  return{x:x/list.length,y:y/list.length};
}
function rebuildRooms(){
  rooms.storage=[];rooms.nursery=[];rooms.trash=[];let qc=null;const qs=[];
  for(let y=0;y<TH;y++)for(let x=0;x<TW;x++){const r=roomG[idx(x,y)];
    if(r===RSTORE)rooms.storage.push({x,y});
    else if(r===RNURS)rooms.nursery.push({x,y});
    else if(r===RTRASH)rooms.trash.push({x,y});
    else if(r===RQUEEN){if(!qc)qc={x,y};qs.push({x,y});}}
  if(qc)rooms.queen=qc;
  rooms.cen={queen:centerOf(qs)||{x:rooms.queen.x,y:rooms.queen.y},
    storage:centerOf(rooms.storage),nursery:centerOf(rooms.nursery),trash:centerOf(rooms.trash)};
  roomsDirty=false;
}

/* ---------- initial colony ---------- */
function spawnInitialColony(){
  const q=rooms.queen;
  const queen=spawnAnt('queen',q.x+.5,q.y+.5);
  for(let i=0;i<8;i++){const p=randRoomTile(RSTORE)||randRoomTile(RNURS);
    if(p)spawnAnt('worker',p.x+.5,p.y+.5)}
  spawnAnt('soldier',rooms.entrance.x+.5,groundY[rooms.entrance.x]-.6);
  spawnAnt('soldier',q.x+2.5,q.y+.5);
  if(queen)queen.task='Ruling the colony 👑';
}

/* ---------- baking ---------- */
function bakeTile(x,y){
  const i=idx(x,y),t=tiles[i],cx=x*TPU,cy=y*TPU;
  solidCtx.clearRect(cx,cy,TPU,TPU);
  if(t===T.AIR){
    if(y<surfaceY[x])return; // sky stays transparent
    const d=clamp((y-surfaceY[x])/130,0,1);
    const h=hash2(x,y,5)*.14;
    solidCtx.fillStyle=`rgb(${(lerp(CAVE_TOP[0],CAVE_BOT[0],d)*(1+h))|0},${(lerp(CAVE_TOP[1],CAVE_BOT[1],d)*(1+h))|0},${(lerp(CAVE_TOP[2],CAVE_BOT[2],d)*(1+h))|0})`;
    solidCtx.fillRect(cx,cy,TPU,TPU);return;
  }
  if(t===T.GRASS){
    const g=SHADE[T.GRASS];solidCtx.fillStyle=g[(hash2(x,y,3)*g.length)|0];solidCtx.fillRect(cx,cy,TPU,1);
    const s=SHADE[T.SOIL];solidCtx.fillStyle=s[(hash2(x,y,4)*s.length)|0];solidCtx.fillRect(cx,cy+1,TPU,1);return;
  }
  const arr=SHADE[t];
  solidCtx.fillStyle=arr[(hash2(x,y,11)*arr.length)|0];solidCtx.fillRect(cx,cy,TPU,TPU);
  const h2=hash2(x,y,23);
  if(h2<.4){solidCtx.fillStyle=arr[arr.length-1];solidCtx.fillRect(cx+((hash2(x,y,31)*TPU)|0),cy+((hash2(x,y,37)*TPU)|0),1,1)}
  if(t===T.ORE&&h2>.45){solidCtx.fillStyle='#e0a83c';solidCtx.fillRect(cx+(h2>.75?1:0),cy+(h2>.75?0:1),1,1)}
  if(t===T.ROOT&&h2>.6){solidCtx.fillStyle='#7a5c38';solidCtx.fillRect(cx,cy+((h2*2)|0),TPU,1)}
}
function bakeWater(x,y){
  const i=idx(x,y),w=water[i],cx=x*TPU,cy=y*TPU;
  waterCtx.clearRect(cx,cy,TPU,TPU);
  if(w>0){waterCtx.fillStyle=`rgba(64,116,196,${(.35+Math.min(1,w/8)*.45).toFixed(3)})`;
    waterCtx.fillRect(cx,cy,TPU,TPU);
    if(w>4){waterCtx.fillStyle='rgba(140,190,240,.5)';waterCtx.fillRect(cx,cy+((hash2(x,y,9)*TPU)|0),1,1)}}
}
function bakeAll(){dirtyS.clear();dirtyW.clear();
  for(let y=0;y<TH;y++)for(let x=0;x<TW;x++){bakeTile(x,y);bakeWater(x,y)}}
function flushDirty(){
  if(dirtyS.size){for(const i of dirtyS){bakeTile(i%TW,(i/TW)|0)}dirtyS.clear()}
  if(dirtyW.size){for(const i of dirtyW){bakeWater(i%TW,(i/TW)|0)}dirtyW.clear()}
}