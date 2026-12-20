"use strict";
/* Клевер · телефонный мост.
   Настольная оболочка общается с приложением через chrome.webview (WebView2).
   На Android тот же протокол сообщений обслуживает JavascriptInterface
   KleverNative, поэтому интерфейс остаётся без изменений. */
(function(){
 console.log("boot: старт, chrome="+typeof window.chrome+", мост="+typeof window.KleverNative);
 // Старые версии Android System WebView не знают эти функции, а оболочка
 // пользуется ими как в настольной версии.
 if(typeof structuredClone!=="function"){
  window.structuredClone=function(value){
   return value===undefined?undefined:JSON.parse(JSON.stringify(value));
  };
 }
 if(typeof Object.hasOwn!=="function"){
  Object.hasOwn=function(target,key){return Object.prototype.hasOwnProperty.call(target,key)};
 }
 const listeners=[];
 const bridge={
  postMessage(message){
   try{
    const json=JSON.stringify(message===undefined?{}:message);
    KleverNative.postMessage(json);
   }catch(error){console.error(error)}
  },
  addEventListener(type,handler){
   if(type==="message"&&typeof handler==="function")listeners.push(handler);
  },
  removeEventListener(type,handler){
   const index=listeners.indexOf(handler);
   if(index>=0)listeners.splice(index,1);
  }
 };
 try{
  window.chrome=window.chrome||{};
  window.chrome.webview=bridge;
  console.log("boot: мост готов, chrome="+typeof window.chrome+", webview="+typeof window.chrome.webview);
 }catch(error){
  console.error("boot: мост не поставился — "+error);
 }
 window.__kleverDispatch=function(data){
  // Строка попадает в logcat: по ней видно, что оболочка дожила до профиля.
  if(data&&data.init)console.log("Клевер: оболочка "+innerWidth+"×"+innerHeight+", тем:"+document.querySelectorAll("body > *").length);
  for(const handler of listeners.slice()){
   try{handler({data})}catch(error){console.error(error)}
  }
 };
 /* Единый обработчик системной кнопки «Назад»: сначала закрывается панель,
    затем снимается полноэкранный режим, потом очередь до истории страницы. */
 window.__kleverBack=function(){
  try{
   if(panel){show("");return true}
   if(document.body.classList.contains("full")){send("full");return true}
  }catch(error){}
  return false;
 };
 /* Долгое нажатие на вкладке закрывает её, как двойной щелчок на компьютере. */
 let pressTimer=0;
 document.addEventListener("pointerdown",event=>{
  const tab=event.target.closest&&event.target.closest(".tab");
  if(!tab||event.target.closest("button"))return;
  clearTimeout(pressTimer);
  pressTimer=setTimeout(()=>{
   pressTimer=0;
   if(navigator.vibrate)navigator.vibrate(12);
   send("close",Number(tab.dataset.id));
  },520);
 },true);
 for(const type of ["pointerup","pointercancel","pointermove"]){
  document.addEventListener(type,()=>{if(pressTimer){clearTimeout(pressTimer);pressTimer=0}},true);
 }
 document.addEventListener("contextmenu",event=>{
  if(event.target.closest&&event.target.closest("input,textarea"))return;
  event.preventDefault();
 });
})();
