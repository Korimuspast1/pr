"use strict";
/* Заставка из настольной версии: обои текущей темы, клевер и приветствие по времени. */
(function(){
 const art=["dusk","stag","bay","blossom","coast","midnight","aurora"];
 function greeting(){
  const hour=new Date().getHours();
  if(hour<5)return "Доброй ночи";
  if(hour<12)return "Доброе утро";
  if(hour<18)return "Добрый день";
  if(hour<23)return "Добрый вечер";
  return "Доброй ночи";
 }
 window.__kleverGreeting=function(preview){
  if(document.getElementById("greeting"))return;
  const scene=art.includes(p.scene)?p.scene:art[Math.max(0,Math.min(art.length-1,p.theme||0))];
  const mark=document.querySelector("#center h1 svg");
  const card=document.createElement("div");
  card.id="greeting";
  card.style.backgroundImage="url("+scene+".jpg)";
  card.innerHTML='<div class="gk">'+(mark?mark.outerHTML:"")+'<strong>'+
   document.querySelector("#center h1 span").textContent+'</strong><span>'+greeting()+'</span></div>';
  document.body.appendChild(card);
  let closed=false;
  const leave=()=>{
   if(closed)return;
   closed=true;
   card.classList.add("out");
   setTimeout(()=>card.remove(),320);
  };
  card.onclick=leave;
  setTimeout(leave,preview?1320:1000);
 };
})();
