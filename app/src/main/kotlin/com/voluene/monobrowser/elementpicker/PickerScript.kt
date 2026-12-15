package com.voluene.monobrowser.elementpicker

/**
 * The page-side script of the element picker. It is injected with `evaluateJavascript` only when the user starts the
 * picker, and defines one frozen object, `window.__monoPick` (top frame only):
 *
 *  - `start(token)` / `stop()`: begin / end picking. While it runs, a touch (or click) highlights the element under the finger
 *    (outline + `tag.class` label); lifting the finger without having scrolled selects it. The page's own clicks, taps and
 *    form submits are swallowed (capture-phase listeners; scrolling still works). A selection is reported through the
 *    `__monoPickBridge` WebMessageListener as `{"t":"sel","k":token,"c":[{tag,id,cl,a,n,s}, ...]}` (the element and its
 *    ancestors up to below `<body>`); the app checks the token, the frame and the origin;
 *  - `test(level, json)`: the app sends selector candidates for the ancestor `level` (0 = the tapped element); the script moves
 *    the highlight to it and answers the index of the first candidate that matches exactly that element (-1: none);
 *  - `preview(on)`: hides / shows the selected element (inline `display:none`, restored exactly);
 *  - `commit(selector)`: ends picking and hides the selector for good in this document (a constructed style sheet, which the
 *    page's CSP cannot block; the same rule is saved by the app, so later visits hide it from the start);
 *  - `unhide(selector)`: takes it back (also out of the adblock engine's style sheets, best effort).
 *
 * Nothing of the page is changed besides the overlay (a child of `<html>`, not of `<body>`, so structural selectors do not
 * see it) and the temporary inline style of the preview.
 */
object PickerScript {
    const val BRIDGE = "__monoPickBridge"
    const val API = "__monoPick"

    val SCRIPT: String = """
(function(){try{
if(window.top!==window||window.__monoPick)return;
var BR=window.__monoPickBridge;
var ATTRS=@ATTRS@,MAXC=@MAXC@;
var S={on:false,token:'',anc:[],level:-1,hov:null,prev:null,ov:null,box:null,lab:null,tStart:null,moved:false,lastTouch:0,raf:0};
var live=[],sheet=null,fb=null,adopted=false;
function applyLive(){
var css=live.map(function(s){return s+'{display:none!important}'}).join('\n');
if(!adopted&&!fb&&window.CSSStyleSheet&&document.adoptedStyleSheets!==undefined){
try{sheet=new CSSStyleSheet();document.adoptedStyleSheets=document.adoptedStyleSheets.concat([sheet]);adopted=true}catch(e){sheet=null}}
if(adopted){try{if(document.adoptedStyleSheets.indexOf(sheet)<0)document.adoptedStyleSheets=document.adoptedStyleSheets.concat([sheet]);sheet.replaceSync(css);return}catch(e){}}
if(!fb){fb=document.createElement('style');(document.head||document.documentElement).appendChild(fb)}
fb.textContent=css}
function norm(sel){try{var t=new CSSStyleSheet();t.insertRule(sel+'{}');return t.cssRules[0].selectorText}catch(e){return sel}}
function purge(sel){
var n=norm(sel);
function scan(sh){try{var rs=sh.cssRules;for(var i=rs.length-1;i>=0;i--){var r=rs[i];
if(!r.selectorText||!r.style||r.style.display!=='none')continue;
var parts=r.selectorText.split(',').map(function(p){return p.trim()});
if(parts.indexOf(n)<0)continue;
if(parts.length===1){sh.deleteRule(i)}else{r.selectorText=parts.filter(function(p){return p!==n}).join(', ')}}}catch(e){}}
var a=document.adoptedStyleSheets||[];for(var k=0;k<a.length;k++)if(a[k]!==sheet)scan(a[k])}
function mk(tag,css){var e=document.createElement(tag);e.style.cssText=css;return e}
function ensureOverlay(){
if(S.ov&&S.ov.isConnected)return;
S.ov=mk('div','all:initial;position:fixed;left:0;top:0;width:0;height:0;z-index:2147483647;pointer-events:none');
S.box=mk('div','all:initial;position:fixed;box-sizing:border-box;pointer-events:none;border:2px solid #1a73e8;background:rgba(26,115,232,.2);box-shadow:0 0 0 1px #fff,0 0 0 3px rgba(0,0,0,.35);display:none');
S.lab=mk('div','all:initial;position:fixed;pointer-events:none;font:600 11px/1.2 monospace;color:#fff;background:#1a73e8;padding:2px 5px;border-radius:3px;max-width:80vw;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;display:none');
S.ov.appendChild(S.box);S.ov.appendChild(S.lab);document.documentElement.appendChild(S.ov)}
function label(e){var t=(e.localName||'?'),id=(typeof e.id==='string'&&e.id)?'#'+e.id.slice(0,30):'';
var c=(!id&&e.classList&&e.classList.length)?'.'+e.classList[0].slice(0,30):'';return t+id+c}
function place(){S.raf=0;var e=S.hov;if(!S.on||!e||!e.isConnected||S.prev){if(S.box)S.box.style.display='none';if(S.lab)S.lab.style.display='none';return}
var r=e.getBoundingClientRect();
if(r.width<1&&r.height<1){S.box.style.display='none';S.lab.style.display='none';return}
var b=S.box.style;b.display='block';b.left=r.left+'px';b.top=r.top+'px';b.width=r.width+'px';b.height=r.height+'px';
var l=S.lab;l.textContent=label(e);l.style.display='block';
var top=r.top-22;if(top<2)top=Math.min(r.top+4,window.innerHeight-24);
l.style.top=top+'px';l.style.left=Math.max(2,Math.min(r.left,window.innerWidth-60))+'px'}
function sched(){if(!S.raf)S.raf=requestAnimationFrame(place)}
function show(e){S.hov=e;ensureOverlay();place()}
function pointEl(x,y){var e=document.elementFromPoint(x,y);
while(e&&e.nodeType===1&&(e===S.ov||(S.ov&&S.ov.contains(e))))e=e.parentElement;return e}
function ok(e){return e&&e.nodeType===1&&e!==document.documentElement&&e!==document.body}
function desc(e){var p=e.parentElement,n=1,s=1;
if(p){var k=p.children;s=0;for(var i=0;i<k.length;i++){if(k[i].localName===e.localName){s++;if(k[i]===e)n=s}}}
var cl=[];if(e.classList)for(var j=0;j<e.classList.length&&j<12;j++)cl.push(e.classList[j]);
var a={};for(var q=0;q<ATTRS.length;q++){var v=e.getAttribute&&e.getAttribute(ATTRS[q]);if(typeof v==='string'&&v)a[ATTRS[q]]=v.slice(0,120)}
return {tag:e.localName||'',id:(typeof e.id==='string'&&e.id.length<=80)?e.id:'',cl:cl,a:a,n:n,s:s}}
function select(e){
if(!ok(e)||!BR||!BR.postMessage)return;
var anc=[],x=e;
while(x&&x.nodeType===1&&x!==document.body&&x!==document.documentElement&&anc.length<MAXC){anc.push(x);x=x.parentElement}
if(!anc.length)return;
unprev();S.anc=anc;S.level=0;show(anc[0]);
BR.postMessage(JSON.stringify({t:'sel',k:S.token,c:anc.map(desc)}))}
function unprev(){var p=S.prev;if(!p)return;S.prev=null;
try{if(p.v)p.e.style.setProperty('display',p.v,p.p);else p.e.style.removeProperty('display');if(!p.e.getAttribute('style'))p.e.removeAttribute('style')}catch(e){}
place()}
function swallow(e){e.stopImmediatePropagation();e.stopPropagation();if(e.cancelable)e.preventDefault()}
function onTouchStart(e){S.lastTouch=Date.now();
if(e.touches.length!==1){S.tStart=null;return}
var t=e.touches[0];S.tStart={x:t.clientX,y:t.clientY};S.moved=false;
var el=pointEl(t.clientX,t.clientY);if(ok(el)&&!S.prev)show(el);
e.stopImmediatePropagation()}
function onTouchMove(e){S.lastTouch=Date.now();
if(S.tStart&&e.touches.length===1){var t=e.touches[0];
if(Math.abs(t.clientX-S.tStart.x)>10||Math.abs(t.clientY-S.tStart.y)>10)S.moved=true}
else S.moved=true;
e.stopImmediatePropagation()}
function onTouchEnd(e){S.lastTouch=Date.now();
var st=S.tStart;S.tStart=null;
if(st&&!S.moved&&e.type==='touchend'){var el=pointEl(st.x,st.y);if(ok(el))select(el);else place()}
else{S.hov=S.level>=0?S.anc[S.level]:null;place()}
e.stopImmediatePropagation()}
function onClick(e){
var fromTouch=Date.now()-S.lastTouch<900;
if(!fromTouch&&e.type==='click'){var el=pointEl(e.clientX,e.clientY);if(ok(el))select(el)}
swallow(e)}
function onMouseMove(e){if(Date.now()-S.lastTouch<900||S.prev||S.level>=0)return;var el=pointEl(e.clientX,e.clientY);if(ok(el))show(el)}
var BLOCK=['click','dblclick','auxclick','contextmenu','mousedown','mouseup','pointerdown','pointerup','submit','dragstart'];
function install(){
window.addEventListener('touchstart',onTouchStart,{capture:true,passive:true});
window.addEventListener('touchmove',onTouchMove,{capture:true,passive:true});
window.addEventListener('touchend',onTouchEnd,{capture:true,passive:true});
window.addEventListener('touchcancel',onTouchEnd,{capture:true,passive:true});
window.addEventListener('mousemove',onMouseMove,{capture:true,passive:true});
BLOCK.forEach(function(n){window.addEventListener(n,n==='click'?onClick:swallow,true)});
window.addEventListener('scroll',sched,{capture:true,passive:true});
window.addEventListener('resize',sched,{passive:true})}
function uninstall(){
window.removeEventListener('touchstart',onTouchStart,true);window.removeEventListener('touchmove',onTouchMove,true);
window.removeEventListener('touchend',onTouchEnd,true);window.removeEventListener('touchcancel',onTouchEnd,true);
window.removeEventListener('mousemove',onMouseMove,true);
BLOCK.forEach(function(n){window.removeEventListener(n,n==='click'?onClick:swallow,true)});
window.removeEventListener('scroll',sched,true);window.removeEventListener('resize',sched)}
function stop(){
unprev();
if(S.on){uninstall();S.on=false}
if(S.ov&&S.ov.parentNode)S.ov.parentNode.removeChild(S.ov);
S.ov=S.box=S.lab=null;S.anc=[];S.level=-1;S.hov=null;S.tStart=null;return 1}
var api={
start:function(token){if(S.on)stop();S.token=String(token||'');S.on=true;S.anc=[];S.level=-1;S.hov=null;install();ensureOverlay();return 1},
stop:stop,
test:function(level,json){
unprev();var el=S.anc[level];if(!el||!el.isConnected)return -1;
var list;try{list=JSON.parse(json)}catch(e){return -1}
if(!Array.isArray(list))return -1;
for(var i=0;i<list.length;i++){try{var m=document.querySelectorAll(list[i]);if(m.length===1&&m[0]===el){S.level=level;show(el);return i}}catch(e){}}
return -1},
preview:function(on){
var el=S.anc[S.level];
if(!on){unprev();return 1}
if(!el||!el.isConnected||S.prev)return 0;
S.prev={e:el,v:el.style.getPropertyValue('display'),p:el.style.getPropertyPriority('display')};
el.style.setProperty('display','none','important');place();return 1},
commit:function(sel){
if(typeof sel!=='string'||!sel)return 0;
try{document.querySelector(sel)}catch(e){return 0}
stop();if(live.indexOf(sel)<0)live.push(sel);applyLive();return 1},
unhide:function(sel){
if(typeof sel!=='string')return 0;
var i=live.indexOf(sel);if(i>=0){live.splice(i,1);applyLive()}
purge(sel);return 1}
};
Object.freeze(api);
Object.defineProperty(window,'__monoPick',{value:api,configurable:false,enumerable:false,writable:false});
}catch(e){}})();
""".trimIndent().replace("@ATTRS@", ElementSelector.STABLE_ATTRS.joinToString(",", "[", "]") { "'$it'" })
        .replace("@MAXC@", ElementSelector.MAX_CHAIN.toString())

    /** `window.__monoPick.<call>` guarded against the script missing (the page navigated away). */
    fun call(function: String, vararg args: String): String =
        "(window.$API?window.$API.$function(${args.joinToString(",")}):-1)"

    /** The source that makes sure the script is there and runs [call] (see [call]). */
    fun run(function: String, vararg args: String): String = SCRIPT + ";" + call(function, *args)
}
