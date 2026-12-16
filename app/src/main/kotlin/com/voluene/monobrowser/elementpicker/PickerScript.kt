package com.voluene.monobrowser.elementpicker

/**
 * The page-side script of the element picker. It is installed as a document-start script (top frame only, normal tabs only,
 * see [com.voluene.monobrowser.browser.ElementPickerController.wire]), i.e. it runs before any script of the page, and it is
 * idle until the user starts the picker.
 *
 * **Trust model.** Nothing the app relies on is a name or a value the page could pre-empt:
 *  - all state lives in the script's closure; the one thing it exposes is the function `window.__monoPickApi` (the app's
 *    `evaluateJavascript` needs an entry point), defined non-writable and non-configurable before any page script, so the
 *    page can neither replace it nor put its own in first. Every call needs a key, random per app run and known only to
 *    the script and the app (it is part of the injected source and of the app's calls). The page can see and call the
 *    function, but cannot use it, and it cannot read the key or the per-start token (both are closure variables, never
 *    stored on an object of the page and never passed through a function the page could have replaced; the script is
 *    strict, so a page function it happens to call cannot read the arguments of its callers). The name is the same for
 *    everyone on purpose: a random one would be visible to every site and tie visits of one app run together;
 *  - the natives it needs (`querySelectorAll`, `elementsFromPoint`, `getAttribute`, `addEventListener`, the message
 *    bridge ...) are captured before the page runs; the message with the token is built by string concatenation, so no
 *    page-replaceable `JSON.stringify` ever sees the token;
 *  - input events are handled only when `isTrusted`, and the listeners are registered first (at document start, on
 *    `window`, capture phase), so while picking they stop the page's own handlers (`stopImmediatePropagation`).
 *
 * The app only starts picking on a WebView the script was installed on ([com.voluene.monobrowser.browser.MonoWebView.pickerReady]):
 * without it, a page's own `__monoPickApi` would be handed the key and the token.
 *
 * What a hostile *page* can still do is lie about its own DOM (it owns it): show a wrong outline or answer `test` wrongly.
 * That cannot put anything but a selector built by the app ([ElementSelector], checked again before saving) into a rule
 * for the page's own host, and the user sees the selector and the preview before saving.
 *
 * Picking: the script covers the viewport with a transparent overlay (in the top layer when the browser has popovers), so
 * taps never reach the page, its iframes or its ads; scrolling and pinch-zoom of the page still work through the overlay.
 * A tap without a scroll selects the topmost page element under the finger (`elementsFromPoint`, overlay skipped). A
 * selection is reported through the `__monoPickBridge` WebMessageListener as
 * `{"t":"sel","k":token,"r":rooted,"c":[{tag,id,cl,a,n,s}, ...]}` (the element and its ancestors; `r` = the chain reaches
 * `<body>`); the app checks the token, the frame and the origin.
 *
 * Calls (`window.__monoPickApi(KEY, command, ...)`): `start(token)`, `stop()`, `test(level, json)` (the app sends candidate selectors
 * for the ancestor `level`; the script moves the highlight to it and answers the index of the first that matches exactly
 * that element, -1 none), `preview(on)` (inline `display:none`, restored exactly), `commit(selector)` (ends picking and
 * hides it in this document through a constructed style sheet, which the page's CSP cannot block) and `unhide(selector)`.
 *
 * Nothing of the page is changed besides the overlay (a child of `<html>`, not of `<body>`, so structural selectors do not
 * see it) and the temporary inline style of the preview.
 */
object PickerScript {
    const val BRIDGE = "__monoPickBridge"
    const val API = "__monoPickApi"

    private val TEMPLATE: String = """
(function(){'use strict';try{
var win=window;
if(win.top!==win)return;
var NAME='@API@',KEY='@KEY@',BRIDGE='@BRIDGE@',ATTRS=@ATTRS@,MAXC=@MAXC@;
if(Object.getOwnPropertyDescriptor(win,NAME))return;
var doc=document,Obj=Object,JS=JSON,DateNow=Date.now;
var uncurry=Function.prototype.bind.bind(Function.prototype.call);
function getter(P,n){var d=Obj.getOwnPropertyDescriptor(P,n);return d&&d.get?uncurry(d.get):function(o){return o[n]}}
var qsa=uncurry(Document.prototype.querySelectorAll),efp=uncurry(Document.prototype.elementsFromPoint);
var mkEl=uncurry(Document.prototype.createElement),getAttr=uncurry(Element.prototype.getAttribute),setAttr=uncurry(Element.prototype.setAttribute);
var rectOf=uncurry(Element.prototype.getBoundingClientRect),append=uncurry(Node.prototype.appendChild),removeChild=uncurry(Node.prototype.removeChild);
var contains=uncurry(Node.prototype.contains),addL=uncurry(EventTarget.prototype.addEventListener),remL=uncurry(EventTarget.prototype.removeEventListener);
var stopNow=uncurry(Event.prototype.stopImmediatePropagation),stopProp=uncurry(Event.prototype.stopPropagation),prevent=uncurry(Event.prototype.preventDefault);
var setText=uncurry(Obj.getOwnPropertyDescriptor(Node.prototype,'textContent').set);
var gTag=getter(Element.prototype,'localName'),gParent=getter(Node.prototype,'parentElement'),gKids=getter(Element.prototype,'children');
var gType=getter(Node.prototype,'nodeType'),gConn=getter(Node.prototype,'isConnected'),gTrusted=getter(Event.prototype,'isTrusted');
var gHtml=getter(Document.prototype,'documentElement'),gBody=getter(Document.prototype,'body'),gHead=getter(Document.prototype,'head');
var gAdopted=getter(Document.prototype,'adoptedStyleSheets');
var rafCall=uncurry(win.requestAnimationFrame),defProp=Obj.defineProperty,stringify=JS.stringify,parse=JS.parse;
var S={on:false,ls:false,token:'',anc:[],level:-1,hov:null,prev:null,ov:null,box:null,lab:null,tStart:null,moved:false,lastTouch:0,raf:0,post:null,br:null};
function bridge(){if(S.post)return true;var b=win[BRIDGE];
if(b&&typeof b.postMessage==='function'){S.br=b;S.post=uncurry(b.postMessage);return true}return false}
try{bridge()}catch(e){}
var live=[],sheet=null,fb=null,adopted=false;
function adopt(s){var cur=gAdopted(doc),n=[],i;for(i=0;i<cur.length;i++)n[n.length]=cur[i];n[n.length]=s;doc.adoptedStyleSheets=n}
function applyLive(){
var css=live.map(function(s){return s+'{display:none!important}'}).join('\n');
if(!adopted&&!fb&&win.CSSStyleSheet&&gAdopted(doc)!==undefined){try{sheet=new CSSStyleSheet();adopt(sheet);adopted=true}catch(e){sheet=null}}
if(adopted){try{var cur=gAdopted(doc),has=false,i;for(i=0;i<cur.length;i++)if(cur[i]===sheet)has=true;if(!has)adopt(sheet);sheet.replaceSync(css);return}catch(e){}}
if(!fb){fb=mkEl(doc,'style');append(gHead(doc)||gHtml(doc),fb)}
setText(fb,css)}
function mk(tag,css){var e=mkEl(doc,tag);setAttr(e,'style',css);return e}
var OV='all:initial;display:block;position:fixed;left:0;top:0;width:100%;height:100%;z-index:2147483647;background:transparent;pointer-events:auto;touch-action:pan-x pan-y pinch-zoom;user-select:none;-webkit-user-select:none;-webkit-touch-callout:none;-webkit-tap-highlight-color:transparent;overflow:hidden';
function ensureOverlay(){
if(S.ov&&gConn(S.ov))return;
S.ov=mk('div',OV);
S.box=mk('div','all:initial;position:fixed;box-sizing:border-box;pointer-events:none;border:2px solid #1a73e8;background:rgba(26,115,232,.2);box-shadow:0 0 0 1px #fff,0 0 0 3px rgba(0,0,0,.35);display:none');
S.lab=mk('div','all:initial;position:fixed;pointer-events:none;font:600 11px/1.2 monospace;color:#fff;background:#1a73e8;padding:2px 5px;border-radius:3px;max-width:80vw;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;display:none');
append(S.ov,S.box);append(S.ov,S.lab);append(gHtml(doc),S.ov);
try{setAttr(S.ov,'popover','manual');S.ov.showPopover()}catch(e){}}
function label(e){var t=gTag(e)||'?',id=getAttr(e,'id')||'',cl=(getAttr(e,'class')||'').trim().split(/\s+/)[0]||'';
return t+(id?'#'+id.slice(0,30):(cl?'.'+cl.slice(0,30):''))}
function place(){S.raf=0;var e=S.hov;
if(!S.on||!e||!gConn(e)||S.prev){if(S.box)S.box.style.display='none';if(S.lab)S.lab.style.display='none';return}
var r=rectOf(e);
if(r.width<1&&r.height<1){S.box.style.display='none';S.lab.style.display='none';return}
var b=S.box.style;b.display='block';b.left=r.left+'px';b.top=r.top+'px';b.width=r.width+'px';b.height=r.height+'px';
var l=S.lab;setText(l,label(e));l.style.display='block';
var top=r.top-22;if(top<2)top=Math.min(r.top+4,win.innerHeight-24);
l.style.top=top+'px';l.style.left=Math.max(2,Math.min(r.left,win.innerWidth-60))+'px'}
function sched(){if(S.on&&!S.raf)S.raf=rafCall(win,place)}
function show(e){S.hov=e;ensureOverlay();place()}
function pointEl(x,y){var l=efp(doc,x,y);
for(var i=0;i<l.length;i++){var e=l[i];if(e===S.ov||(S.ov&&contains(S.ov,e)))continue;return e}return null}
function ok(e){return !!e&&gType(e)===1&&e!==gHtml(doc)&&e!==gBody(doc)}
function desc(e){var p=gParent(e),n=1,s=1,tag=gTag(e);
if(p){var k=gKids(p);s=0;for(var i=0;i<k.length;i++){if(gTag(k[i])===tag){s++;if(k[i]===e)n=s}}}
var cl=(getAttr(e,'class')||'').split(/\s+/).filter(function(c){return c}).slice(0,12);
var a={};for(var q=0;q<ATTRS.length;q++){var v=getAttr(e,ATTRS[q]);if(typeof v==='string'&&v)a[ATTRS[q]]=v.slice(0,120)}
var id=getAttr(e,'id')||'';
return {tag:typeof tag==='string'?tag:'',id:id.length<=80?id:'',cl:cl,a:a,n:n,s:s}}
function select(e){
if(!ok(e)||!bridge())return;
var anc=[],x=e,rooted=0;
while(x&&gType(x)===1){
if(x===gBody(doc)||x===gHtml(doc)){rooted=1;break}
if(anc.length>=MAXC)break;
anc[anc.length]=x;x=gParent(x)}
if(!x)rooted=1;
if(!anc.length)return;
unprev();S.anc=anc;S.level=0;show(anc[0]);
S.post(S.br,'{"t":"sel","k":"'+S.token+'","r":'+rooted+',"c":'+stringify(anc.map(desc))+'}')}
function unprev(){var p=S.prev;if(!p)return;S.prev=null;
try{if(p.v)p.e.style.setProperty('display',p.v,p.p);else p.e.style.removeProperty('display');if(!getAttr(p.e,'style'))p.e.removeAttribute('style')}catch(e){}
place()}
function swallow(e){stopNow(e);stopProp(e);if(e.cancelable)prevent(e)}
function onTouchStart(e){if(!S.on||!gTrusted(e))return;S.lastTouch=DateNow();
if(e.touches.length!==1){S.tStart=null;stopNow(e);return}
var t=e.touches[0];S.tStart={x:t.clientX,y:t.clientY};S.moved=false;
var el=pointEl(t.clientX,t.clientY);if(ok(el)&&!S.prev)show(el);
stopNow(e)}
function onTouchMove(e){if(!S.on||!gTrusted(e))return;S.lastTouch=DateNow();
if(S.tStart&&e.touches.length===1){var t=e.touches[0];
if(Math.abs(t.clientX-S.tStart.x)>10||Math.abs(t.clientY-S.tStart.y)>10)S.moved=true}
else S.moved=true;
stopNow(e)}
function onTouchEnd(e){if(!S.on||!gTrusted(e))return;S.lastTouch=DateNow();
var st=S.tStart;S.tStart=null;
if(st&&!S.moved&&e.type==='touchend'){var el=pointEl(st.x,st.y);if(ok(el))select(el);else place()}
else{S.hov=S.level>=0?S.anc[S.level]:null;place()}
stopNow(e)}
function onClick(e){if(!S.on||!gTrusted(e))return;
var fromTouch=DateNow()-S.lastTouch<900;
if(!fromTouch&&e.type==='click'){var el=pointEl(e.clientX,e.clientY);if(ok(el))select(el)}
swallow(e)}
function onSwallow(e){if(S.on&&gTrusted(e))swallow(e)}
function onMouseMove(e){if(!S.on||!gTrusted(e)||DateNow()-S.lastTouch<900||S.prev||S.level>=0)return;var el=pointEl(e.clientX,e.clientY);if(ok(el))show(el)}
function onScroll(){sched()}
var PASSIVE={capture:true,passive:true},ACTIVE={capture:true};
var SWALLOW=['dblclick','auxclick','contextmenu','mousedown','mouseup','pointerdown','pointerup','pointercancel','submit','dragstart','selectstart'];
function listen(on){
if(S.ls===on)return;S.ls=on;
var fn=on?addL:remL;
fn(win,'touchstart',onTouchStart,PASSIVE);fn(win,'touchmove',onTouchMove,PASSIVE);
fn(win,'touchend',onTouchEnd,PASSIVE);fn(win,'touchcancel',onTouchEnd,PASSIVE);
fn(win,'mousemove',onMouseMove,PASSIVE);fn(win,'scroll',onScroll,PASSIVE);fn(win,'resize',onScroll,PASSIVE);
fn(win,'click',onClick,ACTIVE);
for(var i=0;i<SWALLOW.length;i++)fn(win,SWALLOW[i],onSwallow,ACTIVE)}
function stop(){
unprev();
listen(false);
S.on=false;S.tStart=null;
if(S.ov){try{try{S.ov.hidePopover()}catch(e){}var p=gParent(S.ov);if(p)removeChild(p,S.ov)}catch(e){}}
S.ov=S.box=S.lab=null;S.anc=[];S.level=-1;S.hov=null;return 1}
function start(token){
if(typeof token!=='string'||!token||!bridge())return 0;
if(S.on)stop();
S.token=token;S.on=true;S.anc=[];S.level=-1;S.hov=null;listen(true);ensureOverlay();return 1}
function test(level,json){
unprev();var el=S.anc[level];if(!S.on||!el||!gConn(el))return -1;
var list;try{list=parse(json)}catch(e){return -1}
if(!Array.isArray(list))return -1;
for(var i=0;i<list.length;i++){try{var m=qsa(doc,list[i]);if(m.length===1&&m[0]===el){S.level=level;show(el);return i}}catch(e){}}
return -1}
function preview(on){
if(!S.on)return 0;
var el=S.anc[S.level];
if(!on){unprev();return 1}
if(!el||!gConn(el)||S.prev)return 0;
S.prev={e:el,v:el.style.getPropertyValue('display'),p:el.style.getPropertyPriority('display')};
el.style.setProperty('display','none','important');place();return 1}
function commit(sel){
if(typeof sel!=='string'||!sel)return 0;
try{qsa(doc,sel)}catch(e){return 0}
stop();if(live.indexOf(sel)<0)live.push(sel);applyLive();return 1}
function unhide(sel){
if(typeof sel!=='string')return 0;
var i=live.indexOf(sel);if(i>=0){live.splice(i,1);applyLive()}
return 1}
function api(key,cmd,a,b){
try{
if(key!==KEY)return -1;
switch(cmd){
case 'start':return start(a);
case 'stop':return stop();
case 'test':return test(a,b);
case 'preview':return preview(a);
case 'commit':return commit(a);
case 'unhide':return unhide(a);
case 'ping':return 1}
}catch(e){}
return -1}
defProp(win,NAME,{value:api,configurable:false,enumerable:false,writable:false});
}catch(e){}})();
""".trimIndent()

    /** The document-start script for one app run; [key] is the random key every call to [API] carries. */
    fun script(key: String): String = TEMPLATE
        .replace("@API@", API)
        .replace("@KEY@", key)
        .replace("@BRIDGE@", BRIDGE)
        .replace("@ATTRS@", ElementSelector.STABLE_ATTRS.joinToString(",", "[", "]") { "'$it'" })
        .replace("@MAXC@", ElementSelector.MAX_CHAIN.toString())

    /** `window.__monoPickApi(key, function, args...)`, guarded against the script missing. Answers -1 then. */
    fun call(key: String, function: String, vararg args: String): String {
        val tail = if (args.isEmpty()) "" else "," + args.joinToString(",")
        return "(typeof window.$API==='function'?window.$API(${PickerMessages.jsString(key)},'$function'$tail):-1)"
    }
}
