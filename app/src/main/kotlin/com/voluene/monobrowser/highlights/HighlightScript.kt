package com.voluene.monobrowser.highlights

/**
 * The page-side script of highlights. It is injected with `evaluateJavascript` (never earlier than needed: pages with no
 * highlights and no selection get nothing) and defines one frozen object, `window.__monoHl` (top frame only):
 *
 *  - `apply(json)` replaces the page's highlights by a list of `{i, q, p, s, n}` (id, quote, prefix, suffix, has-note) and
 *    returns how many could not be found (yet);
 *  - `fromSelection(id)` highlights the current (or, within 8 s, the last) selection and returns a JSON string with the
 *    quote and its context, `remove(id)`, `mark(id, hasNote)`, `reveal(id)` (scroll to it, flash it).
 *
 * Drawing uses the CSS Custom Highlight API (`CSS.highlights`, Chromium 105+): the page's DOM is never changed (no wrapper
 * elements to break a framework's rendering), live `Range`s follow later DOM edits, and the colours are semi-transparent
 * grey so they read on light and dark pages alike (a dotted underline marks a highlight that has a note). The style sheet
 * is a constructed one (not blocked by a page's CSP). Without that API `fromSelection` answers `unsupported`.
 *
 * Finding a passage again: the page text is flattened (text nodes in document order, a newline between blocks, `<br>`;
 * script / style / form-field text skipped) and the quote is searched with whitespace-tolerant matching. Several hits are
 * told apart by how much of the stored prefix / suffix surrounds them; if none matches better than the others the highlight
 * is skipped, never guessed. A long quote whose middle changed is still found by its first and last 24 characters. Not
 * found now = retried when the DOM changes (debounced, at most 12 scans per highlight).
 *
 * A tap on a highlight (not on a link / control, no selection) is reported through the `__monoHlBridge` WebMessageListener
 * as `{"t":"tap","id":".."}`; the app validates it (top frame, the tab's origin, a known id) and only ever opens a menu.
 */
object HighlightScript {
    const val BRIDGE = "__monoHlBridge"
    const val API = "__monoHl"
    const val CONTEXT = 48

    val SCRIPT: String = """
(function(){try{
if(window.top!==window||window.__monoHl)return;
var BR=window.__monoHlBridge;
var MAXQ=@MAXQ@,CTX=@CTX@,MAXFLAT=3000000,MAXTRIES=12;
var ok=typeof Highlight==='function'&&!!window.CSS&&!!CSS.highlights&&typeof CSS.highlights.set==='function';
var store=new Map(),hl=null,hln=null,hlf=null,cssDone=false,sheet=null,adopted=false,last=null,obs=null,timer=0,lastScan=0,listening=false;
var SKIP={SCRIPT:1,STYLE:1,NOSCRIPT:1,TEMPLATE:1,TEXTAREA:1,SELECT:1,OPTION:1,TITLE:1,HEAD:1,IFRAME:1,OBJECT:1,CANVAS:1,SVG:1,MATH:1};
var BLOCK={ADDRESS:1,ARTICLE:1,ASIDE:1,BLOCKQUOTE:1,BODY:1,DD:1,DIV:1,DL:1,DT:1,FIELDSET:1,FIGCAPTION:1,FIGURE:1,FOOTER:1,FORM:1,H1:1,H2:1,H3:1,H4:1,H5:1,H6:1,HEADER:1,HR:1,LI:1,MAIN:1,NAV:1,OL:1,P:1,PRE:1,SECTION:1,SUMMARY:1,DETAILS:1,TABLE:1,TBODY:1,TD:1,TFOOT:1,TH:1,THEAD:1,TR:1,UL:1};
function nz(s){return s.replace(/\s+/g,' ')}
function css(){
var c='::highlight(mono-hl){background-color:rgba(128,128,128,.4)}::highlight(mono-hl-note){background-color:rgba(128,128,128,.4);text-decoration:underline dotted;text-decoration-thickness:2px}::highlight(mono-hl-flash){background-color:rgba(128,128,128,.9)}';
try{sheet=new CSSStyleSheet();sheet.replaceSync(c);document.adoptedStyleSheets=document.adoptedStyleSheets.concat([sheet]);adopted=true;cssDone=true;return}catch(e){}
try{var st=document.createElement('style');st.textContent=c;(document.head||document.documentElement).appendChild(st);sheet=st;adopted=false;cssDone=true}catch(e){}
}
function ensure(){
if(!ok)return false;
if(!hl){hl=new Highlight();hln=new Highlight();hlf=new Highlight();hln.priority=1;hlf.priority=2;
CSS.highlights.set('mono-hl',hl);CSS.highlights.set('mono-hl-note',hln);CSS.highlights.set('mono-hl-flash',hlf)}
if(!cssDone||(adopted&&document.adoptedStyleSheets.indexOf(sheet)<0))css();
return true}
function blockOf(n){var e=n;while(e&&e.nodeType===1){if(BLOCK[e.tagName])return e;e=e.parentNode}return e}
function flatten(){
var root=document.body||document.documentElement;if(!root)return null;
var parts=[],ents=[],len=0,sep=false,prev=null,lastCh='',n;
var tw=document.createTreeWalker(root,NodeFilter.SHOW_ELEMENT|NodeFilter.SHOW_TEXT,{acceptNode:function(x){
if(x.nodeType===3)return NodeFilter.FILTER_ACCEPT;
var t=(x.tagName||'').toUpperCase();
if(SKIP[t])return NodeFilter.FILTER_REJECT;
return t==='BR'?NodeFilter.FILTER_ACCEPT:NodeFilter.FILTER_SKIP}});
while((n=tw.nextNode())){
if(n.nodeType===1){sep=true;continue}
var d=n.data;if(!d)continue;
var b=blockOf(n.parentNode);
if((sep||b!==prev)&&len>0&&!/\s/.test(lastCh)){parts.push('\n');len++;lastCh='\n'}
sep=false;prev=b;
ents.push({n:n,s:len,e:len+d.length});parts.push(d);len+=d.length;lastCh=d.charAt(d.length-1);
if(len>MAXFLAT)break}
return {t:parts.join(''),e:ents}}
function rx(q){var ps=q.split(' '),o=[];for(var i=0;i<ps.length;i++){if(ps[i])o.push(ps[i].replace(/[^\w\s]/g,function(c){return '\\'+c}))}return o.length?new RegExp(o.join('\\s+'),'g'):null}
function findAll(t,q,max){var re=rx(q);if(!re)return[];var c=[],m;while((m=re.exec(t))&&c.length<max){c.push([m.index,m.index+m[0].length]);re.lastIndex=m.index+1}return c}
function ctx(t,i,j){return nz(t.slice(Math.max(0,i),Math.max(0,j)))}
function csuf(a,b){var i=0;while(i<a.length&&i<b.length&&a.charAt(a.length-1-i)===b.charAt(b.length-1-i))i++;return i&&/\S/.test(a.slice(a.length-i))?i:0}
function cpre(a,b){var i=0;while(i<a.length&&i<b.length&&a.charAt(i)===b.charAt(i))i++;return i&&/\S/.test(a.slice(0,i))?i:0}
function score(f,h,c){return csuf(h.p,ctx(f.t,c[0]-CTX*2,c[0]))+cpre(h.s,ctx(f.t,c[1],c[1]+CTX*2))}
function fuzzy(f,h){
var q=h.q;if(q.length<60)return null;
var head=q.slice(0,24),tail=q.slice(q.length-24);
var hs=findAll(f.t,head,50),ts=findAll(f.t,tail,50);
if(!hs.length||!ts.length)return null;
var best=null,bs=-1;
for(var i=0;i<hs.length;i++){var hc=hs[i],sc=csuf(h.p,ctx(f.t,hc[0]-CTX*2,hc[0]));
for(var j=0;j<ts.length;j++){var tc=ts[j],span=tc[1]-hc[0];
if(tc[1]>hc[1]&&span<=q.length*1.5+40&&span>=q.length*0.5){var tot=sc+cpre(h.s,ctx(f.t,tc[1],tc[1]+CTX*2));if(tot>bs){bs=tot;best=[hc[0],tc[1]]}break}}}
return best&&(bs>0||(hs.length===1&&ts.length===1))?best:null}
function locate(f,h){
var c=findAll(f.t,h.q,200);
if(!c.length)return fuzzy(f,h);
if(c.length===1)return c[0];
var best=null,bs=0;
for(var i=0;i<c.length;i++){var s=score(f,h,c[i]);if(s>bs){bs=s;best=c[i]}}
return best}
function firstEnd(f,i){var lo=0,hi=f.e.length;while(lo<hi){var m=(lo+hi)>>1;if(f.e[m].e>i)hi=m;else lo=m+1}return lo}
function makeRange(f,a,b){
if(b<=a||!f.e.length)return null;
var i=firstEnd(f,a);if(i>=f.e.length)return null;
var s=f.e[i],so=Math.max(0,a-s.s);
var j=firstEnd(f,b-1),eo,en;
if(j>=f.e.length){en=f.e[f.e.length-1];eo=en.n.data.length}
else if(f.e[j].s<=b-1){en=f.e[j];eo=Math.min(en.n.data.length,b-en.s)}
else if(j>0){en=f.e[j-1];eo=en.n.data.length}else return null;
var r=document.createRange();
try{r.setStart(s.n,so);r.setEnd(en.n,eo)}catch(e){return null}
return r.collapsed?null:r}
function valid(h){var r=h.range;return !!r&&!r.collapsed&&r.startContainer.isConnected&&r.endContainer.isConnected}
function paint(){hl.clear();hln.clear();store.forEach(function(h){if(h.range)(h.n?hln:hl).add(h.range)})}
function scan(){
if(!ensure())return store.size;
var f=null,pend=0;
store.forEach(function(h){
if(valid(h))return;
h.range=null;
if(h.tries>=MAXTRIES){pend++;return}
h.tries++;
if(!f)f=flatten();
if(!f){pend++;return}
var loc=locate(f,h),r=loc&&makeRange(f,loc[0],loc[1]);
if(r)h.range=r;else pend++});
paint();return pend}
function pending(){var need=false;store.forEach(function(h){if(!valid(h)&&h.tries<MAXTRIES)need=true});return need}
function stopWatch(){if(obs){obs.disconnect();obs=null}if(timer){clearTimeout(timer);timer=0}}
function watch(){
if(!pending()){stopWatch();return}
if(obs||typeof MutationObserver!=='function')return;
obs=new MutationObserver(function(){
if(timer)return;
if(!pending()){stopWatch();return}
timer=setTimeout(function(){timer=0;lastScan=Date.now();if(pending())scan();if(!pending())stopWatch()},Math.max(800,3000-(Date.now()-lastScan)))});
obs.observe(document.documentElement,{childList:true,subtree:true,characterData:true})}
function snap(){var s=getSelection();if(s&&s.rangeCount&&!s.isCollapsed)last={r:s.getRangeAt(0).cloneRange(),t:Date.now()}}
function listen(){
if(listening||!ok)return;listening=true;
document.addEventListener('selectionchange',snap,true);
document.addEventListener('click',function(e){
if(!e.isTrusted||!store.size||!BR||!BR.postMessage)return;
var s=getSelection();if(s&&!s.isCollapsed)return;
var t=e.target;if(t&&t.closest&&t.closest('a[href],button,input,textarea,select,[contenteditable]'))return;
var x=e.clientX,y=e.clientY,hit=null;
store.forEach(function(h){if(!valid(h))return;var rs=h.range.getClientRects();for(var i=0;i<rs.length;i++){var r=rs[i];if(x>=r.left-1&&x<=r.right+1&&y>=r.top-1&&y<=r.bottom+1){hit=h;return}}});
if(hit)BR.postMessage(JSON.stringify({t:'tap',id:hit.id}))},true)}
function fail(e){return JSON.stringify({ok:false,e:e})}
function readSel(){var s=getSelection();if(s&&s.rangeCount&&!s.isCollapsed)return s.getRangeAt(0);if(last&&Date.now()-last.t<8000&&last.r.startContainer.isConnected)return last.r;return null}
var api={
apply:function(js){
var a;try{a=JSON.parse(js)}catch(e){return -1}
store.clear();if(hl){hl.clear();hln.clear();hlf.clear()}
if(Array.isArray(a)){for(var i=0;i<a.length&&i<200;i++){var o=a[i];
if(o&&typeof o.i==='string'&&typeof o.q==='string'&&o.q.length&&o.q.length<=MAXQ)store.set(o.i,{id:o.i,q:o.q,p:typeof o.p==='string'?o.p:'',s:typeof o.s==='string'?o.s:'',n:!!o.n,range:null,tries:0})}}
listen();
if(!store.size){stopWatch();return 0}
var p=scan();watch();return p},
fromSelection:function(id){
if(!ensure())return fail('unsupported');
var r=readSel();if(!r)return fail('empty');
var an=r.commonAncestorContainer,el=an.nodeType===1?an:an.parentElement;
if(el&&(el.isContentEditable||(el.closest&&el.closest('textarea,input'))))return fail('editable');
var f=flatten();if(!f)return fail('empty');
var a=-1,b=-1;
for(var i=0;i<f.e.length;i++){var en=f.e[i];
if(!r.intersectsNode(en.n))continue;
var s=en.n===r.startContainer?r.startOffset:0,e=en.n===r.endContainer?r.endOffset:en.n.data.length;
if(e<=s)continue;
if(a<0)a=en.s+s;b=en.s+e}
if(a<0)return fail('empty');
while(a<b&&/\s/.test(f.t.charAt(a)))a++;
while(b>a&&/\s/.test(f.t.charAt(b-1)))b--;
if(b<=a)return fail('empty');
var q=nz(f.t.slice(a,b));
if(q.length>MAXQ)return fail('long');
var h={id:id,q:q,p:ctx(f.t,a-CTX*2,a).slice(-CTX),s:ctx(f.t,b,b+CTX*2).slice(0,CTX),n:false,range:makeRange(f,a,b),tries:0};
if(!h.range)return fail('empty');
store.set(id,h);listen();paint();watch();
try{getSelection().removeAllRanges()}catch(e){}
last=null;
return JSON.stringify({ok:true,q:h.q,p:h.p,s:h.s})},
remove:function(id){store.delete(id);if(hl)paint();if(!pending())stopWatch();return true},
mark:function(id,n){var h=store.get(id);if(h){h.n=!!n;if(hl)paint()}return true},
reveal:function(id){
var h=store.get(id);if(!h||!ensure())return false;
if(!valid(h)){h.tries=0;scan()}
if(!valid(h))return false;
var el=h.range.startContainer.parentElement;
if(el&&el.scrollIntoView)el.scrollIntoView({block:'center'});
hlf.clear();hlf.add(h.range);setTimeout(function(){hlf.clear()},1400);return true},
snap:function(){listen();snap()}
};
Object.defineProperty(window,'__monoHl',{value:Object.freeze(api)});
listen();snap();
}catch(e){}})()
""".trimIndent().replace("\n", "").replace("@MAXQ@", HighlightOps.MAX_QUOTE.toString()).replace("@CTX@", CONTEXT.toString())
}
