package com.voluene.monobrowser.cost

/**
 * The script every page and frame runs (a document-start script; `evaluateJavascript` after the load on a WebView
 * without them): it measures the page and reports to the app through the [BRIDGE] JavaScript interface.
 *
 * What it can see, and what that is worth:
 * - Data: Resource Timing (a PerformanceObserver, so the buffer limit does not matter) gives `transferSize` of every
 *   resource and of the navigation. Cross-origin resources without a `Timing-Allow-Origin` header report 0 for every
 *   size; those that took longer than a cache hit would (> 8 ms) are counted with a typical size of their kind
 *   (`EST`) and the total is flagged as an estimate. Frames report their own resources, which the parent cannot see.
 * - CPU: `longtask` / `long-animation-frame` entries (main-thread work above 50 ms), plus the number of timer callbacks
 *   and animation frames run (counted by wrapping setTimeout / setInterval / requestAnimationFrame; the app turns them
 *   into time, see [CostModel]), plus the number of live intervals.
 * - Media: `<video>` / `<audio>` elements that are playing (Web Audio is covered by the app's own audible state).
 *
 * The report is cumulative and also the way back: `MonoCost.report(json)` returns the minimum time between two runs
 * of a timer callback the app wants for this tab right now (0 = none, see [ThrottlePolicy]); `__monoSlow(ms)` sets it
 * at once in the main frame.
 *
 * The script changes nothing the page can see except the three timer / frame functions it wraps: callbacks keep their
 * arguments and ids, strings of code and non-functions go straight to the original.
 */
object CostScript {
    const val BRIDGE = "MonoCost"
    const val MSG_BRIDGE = "__monoCostMsg"

    val SOURCE: String = """
(function(){try{
var w=window,M=w.$MSG_BRIDGE,B=w.$BRIDGE;
var hasM=!!(M&&typeof M.postMessage==='function'),hasB=!!(B&&typeof B.report==='function');
if((!hasM&&!hasB)||w.__monoCostOn)return;
try{Object.defineProperty(w,'__monoCostOn',{value:1})}catch(e){w.__monoCostOn=1}
var P=w.performance,top=false;try{top=w.top===w}catch(e){}
var doc=Math.random().toString(36).slice(2,10)+Date.now().toString(36);
var S={k:0,e:0,n:0,lt:0,lo:0,t:0,fr:0,v:0,a:0,iv:0},min=0,bg=0,off=0,sent=0;
var L={k:0,e:0,n:0,lt:0,lo:0,t:0,fr:0,v:0,a:0,iv:0};
var EST={script:45000,css:20000,link:20000,img:25000,image:25000,font:30000,fetch:4000,xmlhttprequest:4000,beacon:1000,video:100000,audio:100000,track:5000,other:8000};
var FRAME={iframe:1,frame:1,embed:1,object:1};
function res(e){
S.n++;
var t=e.transferSize||0;
if(t>0){S.k+=t;return}
if((e.encodedBodySize||0)>0||(e.decodedBodySize||0)>0)return;
if(FRAME[e.initiatorType]||!(e.duration>8))return;
S.e+=EST[e.initiatorType]||EST.other}
function obs(type,fn){try{var o=new PerformanceObserver(function(l){try{l.getEntries().forEach(fn)}catch(e){}});o.observe({type:type,buffered:true})}catch(e){}}
obs('resource',res);
if(top){
obs('navigation',function(e){S.n++;S.k+=e.transferSize||0});
var sup=w.PerformanceObserver&&PerformanceObserver.supportedEntryTypes;
if(sup&&sup.indexOf('long-animation-frame')>=0){obs('long-animation-frame',function(e){S.lo+=e.duration})}
else{obs('longtask',function(e){S.lt+=e.duration});obs('long-animation-frame',function(e){S.lo+=e.duration})}
}
var ost=w.setTimeout,osi=w.setInterval,oci=w.clearInterval,oraf=w.requestAnimationFrame,A=Array.prototype.slice,ivs={};
function runSt(f){S.t++;return f.call(w)}
function runStA(f,a){S.t++;return f.apply(w,a)}
w.setTimeout=function(f,d){
if(typeof f!=='function')return ost.apply(w,arguments);
var dd=+d||0;if(min>dd)dd=min;
if(arguments.length<=2)return ost(runSt,dd,f);
return ost(runStA,dd,f,A.call(arguments,2))};
w.setInterval=function(f,d){
if(typeof f!=='function')return osi.apply(w,arguments);
var last=0,hasArgs=arguments.length>2,a=hasArgs?A.call(arguments,2):null;
var id=osi(function(){if(min>0){var n=Date.now();if(n-last<min)return;last=n}S.t++;return hasArgs?f.apply(w,a):f.call(w)},d);
if(!ivs[id]){ivs[id]=1;S.iv++}
return id};
w.clearInterval=function(id){if(ivs[id]){delete ivs[id];S.iv--}return oci.apply(w,arguments)};
if(oraf)w.requestAnimationFrame=function(f){
if(typeof f!=='function')return oraf.apply(w,arguments);
S.fr++;return oraf.call(w,f)};
function playing(list){for(var i=0;i<list.length;i++){var e=list[i];if(!e.paused&&!e.ended&&e.readyState>2)return true}return false}
function changed(){return S.k!==L.k||S.e!==L.e||S.n!==L.n||S.lt!==L.lt||S.lo!==L.lo||S.t!==L.t||S.fr!==L.fr||S.v!==L.v||S.a!==L.a||S.iv!==L.iv}
function applyReply(r){
if(r===-1){off=1;min=0;return}
if(typeof r==='number'&&r>=0){bg=r&1;min=r>>>1}else{min=0}}
if(hasM){try{M.onmessage=function(e){if(e)applyReply(+e.data)}}catch(e){}}
var last=P.now();
function send(end){
if(off&&!end)return;
try{
var n=P.now(),dt=n-last;last=n;
var d=document;
if(playing(d.getElementsByTagName('video')))S.v+=dt;else if(playing(d.getElementsByTagName('audio')))S.a+=dt;
if(!top&&sent&&!end&&!changed())return;
sent=1;L.k=S.k;L.e=S.e;L.n=S.n;L.lt=S.lt;L.lo=S.lo;L.t=S.t;L.fr=S.fr;L.v=S.v;L.a=S.a;L.iv=S.iv;
var pr=location.protocol,host=(top&&(pr==='http:'||pr==='https:'))?location.hostname:'';
var o={d:doc,t:Math.round(n),top:top?1:0,h:host,hid:d.hidden?1:0,end:end?1:0,k:S.k,e:S.e,n:S.n,lt:Math.round(S.lt),lo:Math.round(S.lo),f:S.t,fr:S.fr,v:Math.round(S.v),a:Math.round(S.a),iv:S.iv};
var payload=JSON.stringify(o);
if(hasM){M.postMessage(payload)}else{applyReply(B.report(payload))}
}catch(e){}}
function tick(){if(off)return;send(false);if(!off)ost(tick,(bg||document.hidden)?20000:5000)}
ost(tick,3000);
document.addEventListener('visibilitychange',function(){send(false)},true);
w.addEventListener('pagehide',function(){send(true)},true);
try{Object.defineProperty(w,'__monoSlow',{value:function(ms){min=ms>0?ms|0:0},configurable:true})}catch(e){}
}catch(e){}})();
"""
}
