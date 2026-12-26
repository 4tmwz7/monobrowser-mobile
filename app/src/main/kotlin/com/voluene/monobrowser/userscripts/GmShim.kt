package com.voluene.monobrowser.userscripts

/**
 * The page side of the GM functions, as statements inside a script's wrapper (strict code; it defines `__api`). It runs at
 * document start, before any script of the page, and keeps its own references to every built-in it needs later. The page
 * may replace any of them, or add properties to `Object.prototype` / `Array.prototype` afterwards, and still sees neither
 * the token nor what a script stores or receives, and cannot change a request:
 *  - fields of the script's objects come from the object or its classes, never from `Object.prototype`;
 *  - objects built here have no prototype or all their fields;
 *  - whatever a promise of ours resolves to has its own `then`, and the promises carry their own methods.
 * Pure.
 */
internal object GmShim {
    /** [info]: the `GM_info` object literal; [token] null = no app side (only `GM_addStyle`, `GM_info`, `GM_log`). */
    fun script(info: String, token: String?, values: Boolean, requests: Boolean): String = buildString {
        append(base(info))
        if (token == null || (!values && !requests)) return@buildString
        append("var __t='").append(token).append("';\n")
        if (values) append(VALUES)
        if (requests) append(REQUESTS)
    }

    private fun base(info: String) = """
var __info=$info,__P=Promise,__apply=Reflect.apply,__log=console.log.bind(console),__err=console.error.bind(console);
var __bind=function(f){return Function.prototype.call.bind(f);};
var __create=Object.create,__def=Object.defineProperty,__proto=Object.getPrototypeOf,__keys=Object.keys,__OP=Object.prototype,__AP=Array.prototype;
var __has=__bind(Object.prototype.hasOwnProperty),__then=Promise.prototype.then,__Str=String,__TypeError=TypeError;
var __S=JSON.stringify,__isArray=Array.isArray,__finite=Number.isFinite,__time=__bind(Date.prototype.getTime),__iso=__bind(Date.prototype.toISOString);
var __hide=function(o,k,v){var d=__create(null);d.value=v;d.writable=true;d.configurable=true;__def(o,k,d);};
var __pick=function(o,k){for(var p=o;p!==null&&p!==void 0&&p!==__OP&&p!==__AP;p=__proto(p))if(__has(p,k))return o[k];};
var __plain=function(v){if(v!==null&&typeof v==='object'&&__pick(v,'then')===void 0){try{__hide(v,'then',void 0);}catch(e){}}return v;};
var __own=function(p){
__hide(p,'constructor',void 0);
__hide(p,'then',function(a,b){return __own(__apply(__then,this,[a,b]));});
__hide(p,'catch',function(b){return this.then(void 0,b);});
__hide(p,'finally',function(f){
if(typeof f!=='function')return this.then(f,f);
var after=function(next){return __own(new __P(function(ok){ok(f());})).then(next);};
return this.then(function(v){return after(function(){return v;});},function(e){return after(function(){throw e;});});});
return p;};
var __json=function(value){
var walk=function(v,key,up){
if(v!==null&&typeof v==='object'){
var t;try{t=__time(v);}catch(e){}
if(t!==void 0&&!__has(v,'toJSON'))return __finite(t)?__S(__iso(v)):'null';
var to=__pick(v,'toJSON');if(typeof to==='function')v=__apply(to,v,[key]);}
if(v===null)return 'null';
var type=typeof v;
if(type==='string')return __S(v);
if(type==='number')return __finite(v)?__S(v):'null';
if(type==='boolean')return v?'true':'false';
if(type==='bigint')throw new __TypeError('a BigInt has no JSON form');
if(type!=='object')return;
for(var u=up;u;u=u.up)if(u.v===v)throw new __TypeError('a cyclic value has no JSON form');
var here={v:v,up:up},out='';
if(__isArray(v)){for(var i=0;i<v.length;i++){var item=walk(__has(v,i)?v[i]:void 0,''+i,here);out+=(i?',':'')+(item===void 0?'null':item);}return '['+out+']';}
var names=__keys(v);for(var j=0;j<names.length;j++){var s=walk(v[names[j]],names[j],here);if(s!==void 0)out+=(out?',':'')+__S(names[j])+':'+s;}
return '{'+out+'}';};
return walk(value,'',null);};
var __style=function(css){var s=document.createElement('style');s.textContent=__Str(css);(document.head||document.documentElement).appendChild(s);return s;};
var __later=function(f){return __own(new __P(function(ok,no){try{ok(__plain(f()));}catch(e){no(e);}}));};
var __api={GM_info:__info,GM_addStyle:__style,GM_log:function(m){__log(m);},GM:{info:__info,addStyle:function(css){return __later(function(){return __style(css);});},log:function(m){__log(m);}}};
""".trimStart()

    private val VALUES = """
(function(){
var B=window.${GmApi.VALUES};if(!B)return;
var call=B.values.bind(B),P=JSON.parse,slice=__bind(String.prototype.slice);
var get=function(k,d){var r=call(__t,'get',__Str(k),'');return r&&r[0]==='v'?__plain(P(slice(r,1))):d;};
var del=function(k){call(__t,'delete',__Str(k),'');};
var set=function(k,v){var j=__json(v);if(j===void 0){del(k);return;}var r=call(__t,'set',__Str(k),j);if(r)__err('GM_setValue: '+r);};
var list=function(){return __plain(P(call(__t,'list','','')));};
__api.GM_getValue=get;__api.GM_setValue=set;__api.GM_deleteValue=del;__api.GM_listValues=list;
__api.GM.getValue=function(k,d){return __later(function(){return get(k,d);});};
__api.GM.setValue=function(k,v){return __later(function(){set(k,v);});};
__api.GM.deleteValue=function(k){return __later(function(){del(k);});};
__api.GM.listValues=function(){return __later(list);};
})();
""".trimStart()

    private val REQUESTS = """
(function(){
var N=window.${GmApi.NET};if(!N)return;
var getter=function(o,k){return __bind(Object.getOwnPropertyDescriptor(o,k).get);};
var P=JSON.parse,Num=Number,floor=Math.floor,min=Math.min,U=URL,BL=Blob,FR=FileReader,DP=DOMParser,A=atob,E=btoa,BY=Uint8Array,AB=ArrayBuffer,Err=Error,chr=String.fromCharCode,isView=ArrayBuffer.isView,IT=Symbol.iterator;
var ex=__bind(RegExp.prototype.exec),code=__bind(String.prototype.charCodeAt),slice=__bind(String.prototype.slice),lower=__bind(String.prototype.toLowerCase),TA=__proto(BY.prototype);
var href=getter(U.prototype,'href'),abSize=getter(AB.prototype,'byteLength'),taBuf=getter(TA,'buffer'),taAt=getter(TA,'byteOffset'),taSize=getter(TA,'byteLength');
var dvBuf=getter(DataView.prototype,'buffer'),dvAt=getter(DataView.prototype,'byteOffset'),dvSize=getter(DataView.prototype,'byteLength');
var blobSize=getter(BL.prototype,'size'),blobType=getter(BL.prototype,'type'),fileName=getter(File.prototype,'name');
var params=__bind(URLSearchParams.prototype.toString),each=__bind(FormData.prototype.forEach),parse=__bind(DP.prototype.parseFromString);
var listen=__bind(EventTarget.prototype.addEventListener),read=__bind(FR.prototype.readAsArrayBuffer),result=getter(FR.prototype,'result');
var data=getter(MessageEvent.prototype,'data');
var send=N.postMessage.bind(N),seq=0,run=slice(Math.random().toString(36),2)+slice(Math.random().toString(36),2),pend=__create(null);
var OPTIONS=['url','method','headers','data','body','binary','timeout','context','responseType','overrideMimeType','anonymous','user','password','onload','onerror','ontimeout','onabort','onloadstart','onloadend','onprogress','onreadystatechange'];
var options=function(d){var o=__create(null);for(var i=0;i<OPTIONS.length;i++)o[OPTIONS[i]]=__pick(d,OPTIONS[i]);return o;};
var headers=function(given){var h=__create(null);
for(var p=given;p!==null&&typeof p==='object'&&p!==__OP&&p!==__AP;p=__proto(p)){var k=__keys(p);for(var i=0;i<k.length;i++){if(k[i] in h)continue;var v=given[k[i]];if(typeof v!=='function')h[k[i]]=__Str(v);}}
return h;};
var address=function(u){if(typeof u==='string')return u;try{return href(u);}catch(e){}var h=__pick(u,'href');return __Str(h===void 0?u:h);};
var attempt=function(f,x){try{return f(x);}catch(e){}};
var bytes=function(b64){var s=A(b64),n=s.length,buffer=new AB(n),a=new BY(buffer);for(var i=0;i<n;i++)a[i]=code(s,i);return{buffer:buffer,array:a};};
var base64=function(a,n){var s='';for(var i=0;i<n;i+=8192){var part=__create(null),m=min(8192,n-i);for(var j=0;j<m;j++)part[j]=a[i+j];part.length=m;s+=__apply(chr,null,part);}return E(s);};
var makeBlob=function(items,n,type){var list=__create(null),o=__create(null);
list[IT]=function(){var i=0,it=__create(null);it.next=function(){var r=__create(null);r.done=i>=n;if(!r.done)r.value=items[i++];return r;};return it;};
o.type=type;o.endings='transparent';return new BL(list,o);};
var crlf=function(s){var o='';for(var i=0;i<s.length;i++){var c=s[i];if(c==='\r'){o+='\r\n';if(s[i+1]==='\n')i++;}else o+=c==='\n'?'\r\n':c;}return o;};
var quoted=function(s){var o='';for(var i=0;i<s.length;i++){var c=s[i];o+=c==='"'?'%22':c==='\r'?'%0D':c==='\n'?'%0A':c;}return o;};
var multipart=function(form,boundary){var items=__create(null),n=0;
each(form,function(value,name){var head='--'+boundary+'\r\nContent-Disposition: form-data; name="'+quoted(crlf(name))+'"';
if(typeof value==='string'){items[n++]=head+'\r\n\r\n'+crlf(value)+'\r\n';return;}
items[n++]=head+'; filename="'+quoted(fileName(value))+'"\r\nContent-Type: '+(blobType(value)||'application/octet-stream')+'\r\n\r\n';items[n++]=value;items[n++]='\r\n';});
items[n++]='--'+boundary+'--\r\n';
return makeBlob(items,n,'');};
var fire=function(d,name,r){var f=d[name];if(typeof f==='function'){try{__apply(f,r,[r]);}catch(e){__err(e);}}};
var response=function(q,m,state){
var d=q.d,type=lower(__Str(d.responseType||''));
var r={readyState:state,status:m.status||0,statusText:m.statusText||'',finalUrl:m.finalUrl||q.url,responseURL:m.finalUrl||q.url,responseHeaders:m.headers||'',context:d.context,response:null,responseText:'',responseXML:null,error:'',loaded:m.loaded||0,total:m.total>=0?m.total:0,lengthComputable:m.total>=0};
__hide(r,'then',void 0);
if(state!==4||m.type!=='load')return r;
var body=m.body||'';
if(m.b64){var b=bytes(body);
if(type==='blob'){var ct='',items=__create(null),hs=ex(/^content-type:\s*(.*)$/im,r.responseHeaders);if(hs)ct=hs[1];items[0]=b.array;r.response=makeBlob(items,1,ct);}else r.response=b.buffer;
__plain(r.response);return r;}
r.responseText=body;
if(type==='json'){try{r.response=P(body);}catch(e){r.response=null;}}
else if(type==='document'){try{r.responseXML=parse(new DP(),body,ex(/^content-type:[^\n]*[\/+]xml/im,r.responseHeaders)?'text/xml':'text/html');}catch(e){}r.response=r.responseXML;}
else r.response=body;
__plain(r.response);
return r;};
N.addEventListener('message',function(e){
var m=__create(null);
try{var got=P(__has(e,'data')?e.data:data(e)),k=__keys(got);for(var i=0;i<k.length;i++)m[k[i]]=got[k[i]];}catch(x){return;}
var q=pend[m.id];if(!q)return;
var d=q.d,r;
if(m.type==='progress'){r=response(q,m,3);fire(d,'onreadystatechange',r);fire(d,'onprogress',r);return;}
delete pend[m.id];
r=response(q,m,4);
fire(d,'onreadystatechange',r);
if(m.type==='load')fire(d,'onload',r);
else{r.error=m.error||m.type;if(m.error)__err('GM_xmlhttpRequest: '+m.error);fire(d,m.type==='timeout'?'ontimeout':'onerror',r);}
fire(d,'onloadend',r);});
var request=function(d){
var o=options(d);
if(!d||!o.url)throw new Err('GM_xmlhttpRequest: no url');
var id=run+(++seq),url=href(new U(address(o.url),location.href)),q={d:o,url:url};
var type=lower(__Str(o.responseType||'')),h=headers(o.headers),names=__keys(h),typed=false;
for(var i=0;i<names.length;i++)if(ex(/^content-type$/i,names[i]))typed=true;
var out=__create(null),ms=Num(o.timeout);out.op='send';out.id=id;out.url=url;out.method=__Str(o.method||'GET');out.headers=h;out.timeout=ms>0&&ms<Infinity?floor(min(ms,2147483647)):0;
out.binary=type==='arraybuffer'||type==='blob'||type==='stream';out.anonymous=!!o.anonymous;
var cs=ex(/charset=([^;\s]+)/i,__Str(o.overrideMimeType||''));if(cs)out.charset=cs[1];
if(o.user!==void 0&&o.user!==null)h.Authorization='Basic '+E(__Str(o.user)+':'+__Str(o.password===void 0||o.password===null?'':o.password));
var body=o.data,later=null,implied='';if(body===void 0||body===null)body=o.body;
if(body===void 0||body===null){}
else if(typeof body==='string'){out.body=body;if(o.binary){out.b64=true;var raw=new BY(body.length);for(var j=0;j<body.length;j++)raw[j]=code(body,j)&255;out.body=base64(raw,body.length);}}
else if(typeof body!=='object')out.body=__Str(body);
else{var size=attempt(abSize,body),view=null,text;
if(size!==void 0)view=new BY(body);
else if(isView(body)){size=attempt(taSize,body);if(size!==void 0)view=new BY(taBuf(body),taAt(body),size);else{size=dvSize(body);view=new BY(dvBuf(body),dvAt(body),size);}}
if(view!==null){out.body=base64(view,size);out.b64=true;}
else if((text=attempt(params,body))!==void 0){out.body=text;implied='application/x-www-form-urlencoded;charset=UTF-8';}
else if(attempt(function(f){each(f,function(){});return true;},body)){var boundary='----MonoBrowserForm'+run+(++seq);later=multipart(body,boundary);implied='multipart/form-data; boundary='+boundary;}
else if(attempt(blobSize,body)!==void 0){later=body;implied=blobType(body);}
else out.body=__json(body);}
if(implied&&!typed)h['Content-Type']=implied;
pend[id]=q;
var go=function(){if(pend[id])send(__t+'\n'+__S(out));};
var failed=function(){if(!pend[id])return;delete pend[id];var m=__create(null);m.type='error';var r=response(q,m,4);r.error='body';fire(o,'onerror',r);fire(o,'onloadend',r);};
if(later===null)go();
else{var reader=new FR();listen(reader,'loadend',function(){var buffer=result(reader);if(buffer===null){failed();return;}out.body=base64(new BY(buffer),abSize(buffer));out.b64=true;go();});read(reader,later);}
fire(o,'onloadstart',response(q,__create(null),1));
return __plain({abort:function(){if(!pend[id])return;delete pend[id];var a=__create(null);a.op='abort';a.id=id;send(__t+'\n'+__S(a));var r=response(q,__create(null),0);fire(o,'onabort',r);fire(o,'onloadend',r);}});};
__api.GM_xmlhttpRequest=request;
__api.GM.xmlHttpRequest=function(d){
var control,p=__own(new __P(function(ok,no){
var c=options(d);
var chain=function(name,done){var old=c[name];c[name]=function(r){try{if(typeof old==='function')__apply(old,this,[r]);}finally{done(r);}};};
chain('onload',ok);chain('onerror',no);chain('ontimeout',no);chain('onabort',no);
control=request(c);}));
__hide(p,'abort',function(){if(control)control.abort();});
return p;};
})();
""".trimStart()
}
