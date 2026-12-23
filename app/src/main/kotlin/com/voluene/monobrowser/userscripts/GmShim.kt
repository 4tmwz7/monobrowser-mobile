package com.voluene.monobrowser.userscripts

/**
 * The page side of the GM functions, as statements inside a script's wrapper (strict code; it defines `__api`). It runs at
 * document start, before any script of the page, and keeps its own references to every built-in it needs later (`JSON`,
 * `String.prototype.slice`, the `data` getter of a message...): a page that replaces those afterwards sees neither the
 * token nor what a script stores or receives. Pure.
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
var __style=function(css){var s=document.createElement('style');s.textContent=String(css);(document.head||document.documentElement).appendChild(s);return s;};
var __later=function(f){return new __P(function(ok,no){try{ok(f());}catch(e){no(e);}});};
var __api={GM_info:__info,GM_addStyle:__style,GM_log:function(m){__log(m);},GM:{info:__info,addStyle:function(css){return __later(function(){return __style(css);});},log:function(m){__log(m);}}};
""".trimStart()

    private val VALUES = """
(function(){
var B=window.${GmApi.VALUES};if(!B)return;
var call=B.values.bind(B),S=JSON.stringify,P=JSON.parse,slice=Function.prototype.call.bind(String.prototype.slice);
var get=function(k,d){var r=call(__t,'get',String(k),'');return r&&r[0]==='v'?P(slice(r,1)):d;};
var del=function(k){call(__t,'delete',String(k),'');};
var set=function(k,v){var j=S(v);if(j===undefined){del(k);return;}var r=call(__t,'set',String(k),j);if(r)__err('GM_setValue: '+r);};
var list=function(){return P(call(__t,'list','',''));};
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
var bindCall=function(f){return Function.prototype.call.bind(f);};
var S=JSON.stringify,P=JSON.parse,U=URL,R=Response,BL=Blob,DP=DOMParser,A=atob,E=btoa,BY=Uint8Array,chr=String.fromCharCode,apply=__apply,keys=Object.keys,make=Object.create,ex=bindCall(RegExp.prototype.exec);
var slice=bindCall(String.prototype.slice),code=bindCall(String.prototype.charCodeAt),sub=bindCall(Uint8Array.prototype.subarray);
var data=bindCall(Object.getOwnPropertyDescriptor(MessageEvent.prototype,'data').get);
var href=bindCall(Object.getOwnPropertyDescriptor(URL.prototype,'href').get);
var rbuf=bindCall(Response.prototype.arrayBuffer),rhead=bindCall(Object.getOwnPropertyDescriptor(Response.prototype,'headers').get),hget=bindCall(Headers.prototype.get);
var then=bindCall(Promise.prototype.then),parse=bindCall(DOMParser.prototype.parseFromString);
var send=N.postMessage.bind(N),seq=0,run=slice(Math.random().toString(36),2)+slice(Math.random().toString(36),2),pend=make(null);
var bytes=function(b64){var s=A(b64),n=s.length,a=new BY(n);for(var i=0;i<n;i++)a[i]=code(s,i);return a;};
var base64=function(a){var s='';for(var i=0;i<a.length;i+=8192)s+=apply(chr,null,sub(a,i,i+8192));return E(s);};
var fire=function(d,name,r){var f=d[name];if(typeof f==='function'){try{apply(f,r,[r]);}catch(e){__err(e);}}};
var response=function(q,m,state){
var d=q.d,type=String(d.responseType||'').toLowerCase(),r={readyState:state,status:m.status||0,statusText:m.statusText||'',finalUrl:m.finalUrl||q.url,responseURL:m.finalUrl||q.url,responseHeaders:m.headers||'',context:d.context,response:null,responseText:'',responseXML:null};
if(state!==4||m.type!=='load')return r;
var body=m.body||'';
if(m.b64){var b=bytes(body);
if(type==='blob'){var ct='';var hs=ex(/^content-type:\s*(.*)$/im,r.responseHeaders);if(hs)ct=hs[1];r.response=new BL([b],{type:ct});}else r.response=b.buffer;
return r;}
r.responseText=body;
if(type==='json'){try{r.response=P(body);}catch(e){r.response=null;}}
else if(type==='document'){try{r.responseXML=parse(new DP(),body,ex(/^content-type:[^\n]*[\/+]xml/im,r.responseHeaders)?'text/xml':'text/html');}catch(e){}r.response=r.responseXML;}
else r.response=body;
return r;};
N.addEventListener('message',function(e){
var m;try{m=P(data(e));}catch(x){return;}
var q=m&&pend[m.id];if(!q)return;
var d=q.d,r;
if(m.type==='progress'){r=response(q,m,3);r.lengthComputable=m.total>=0;r.loaded=m.loaded||0;r.total=m.total>=0?m.total:0;fire(d,'onreadystatechange',r);fire(d,'onprogress',r);return;}
delete pend[m.id];
r=response(q,m,4);
fire(d,'onreadystatechange',r);
if(m.type==='load')fire(d,'onload',r);
else{r.error=m.error||m.type;if(m.error)__err('GM_xmlhttpRequest: '+m.error);fire(d,m.type==='timeout'?'ontimeout':'onerror',r);}
fire(d,'onloadend',r);});
var request=function(d){
if(!d||!d.url)throw new Error('GM_xmlhttpRequest: no url');
var id=run+(++seq),url=href(new U(String(d.url&&d.url.href||d.url),location.href)),q={d:d,url:url};
var type=String(d.responseType||'').toLowerCase(),h=make(null),given=d.headers||{},names=keys(given),typed=false;
for(var i=0;i<names.length;i++){h[names[i]]=String(given[names[i]]);if(/^content-type$/i.test(names[i]))typed=true;}
var out=make(null);out.op='send';out.id=id;out.url=url;out.method=String(d.method||'GET');out.headers=h;out.timeout=Math.max(0,Number(d.timeout)||0);
out.binary=type==='arraybuffer'||type==='blob'||type==='stream';out.anonymous=!!d.anonymous;
var cs=/charset=([^;\s]+)/i.exec(String(d.overrideMimeType||''));if(cs)out.charset=cs[1];
if(d.user!=null)h.Authorization='Basic '+E(String(d.user)+':'+String(d.password==null?'':d.password));
pend[id]=q;
var go=function(){if(pend[id])send(__t+'\n'+S(out));};
var body=d.data;if(body==null)body=d.body;
if(body==null)go();
else if(typeof body==='string'){out.body=body;if(d.binary){out.b64=true;var raw=new BY(body.length);for(var j=0;j<body.length;j++)raw[j]=code(body,j)&255;out.body=base64(raw);}go();}
else{var wrapped=new R(Object.prototype.toString.call(body)==='[object Object]'?S(body):body),ct=hget(rhead(wrapped),'content-type');
if(ct&&!typed)h['Content-Type']=ct;
then(rbuf(wrapped),function(b){out.body=base64(new BY(b));out.b64=true;go();},function(){delete pend[id];var r=response(q,{type:'error'},4);r.error='body';fire(d,'onerror',r);fire(d,'onloadend',r);});}
fire(d,'onloadstart',response(q,{},1));
return{abort:function(){if(!pend[id])return;delete pend[id];var a=make(null);a.op='abort';a.id=id;send(__t+'\n'+S(a));var r=response(q,{},0);fire(d,'onabort',r);fire(d,'onloadend',r);}};};
__api.GM_xmlhttpRequest=request;
__api.GM.xmlHttpRequest=function(d){
var control,p=new __P(function(ok,no){
var c={};for(var k in d)c[k]=d[k];
var chain=function(name,done){var old=d[name];c[name]=function(r){try{if(typeof old==='function')__apply(old,this,[r]);}finally{done(r);}};};
chain('onload',ok);chain('onerror',no);chain('ontimeout',no);chain('onabort',no);
control=request(c);});
p.abort=function(){if(control)control.abort();};
return p;};
})();
""".trimStart()
}
