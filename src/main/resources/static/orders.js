'use strict';
(()=>{
 const esc = value => String(value??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
 const state = o=>({SUCCESS:'抢券成功',FAILED:'抢券失败',PENDING:'处理中'}[o.status]||'待确认');
 const payments={UNPAID:'待支付',PAID:'已支付',CANCELLED:'已取消',CLOSED:'超时关闭'};
 function payment(o) {
   return o.status==='SUCCESS' && Object.hasOwn(payments,o.paymentStatus) ? o.paymentStatus : '';
 }
 const filters={ALL:'全部',PENDING:'处理中',UNPAID:'待支付',PAID:'已支付',CANCELLED:'已取消/超时',FAILED:'抢券失败'};
 function group(o){
   const pay=payment(o);
   return pay==='CLOSED'?'CANCELLED':pay||o.status;
 }
 function actions(o) {
   const status=payment(o);
   if(!status)return '';
   if(status==='UNPAID')return '<section class="ord-box checkout"><div class="ord-title"><h2>待支付 '+(o.payValue==null?'':'¥'+(o.payValue/100).toFixed(2))+'</h2>'+
      (o.expiresAt?'<span>剩余 <time data-expiry="'+esc(o.expiresAt)+'"></time></span>':'')+'</div>'+
      '<p>下单后 15 分钟内可模拟支付，不会扣款。取消或超时关闭后，同一场活动不能再抢。</p>'+
      '<div class="ord-actions"><button data-action="pay">模拟支付</button><button data-action="cancel">取消订单</button></div></section>';
   if(status==='PAID')return '<p class="ord-success-note">模拟支付已完成，未实际扣款，体验券不可核销。</p>';
   return '<p class="ord-note">'+payments[status]+'。'+(o.stockReturned?'库存已返还。':'库存返还待确认，可稍后刷新状态。')+'本场活动不可重复抢券。</p>';
 }
 function card(o,detail){
   const pay=payment(o);
   const badge=pay?'<span class="pay-tag pay-'+pay+'" data-payment="'+pay+'">'+payments[pay]+'</span>':'';
   const terminal=pay && pay!=='UNPAID';
   const result=pay&&!detail?'':'<b class="ord-'+esc(o.status)+(terminal?' ord-settled':'')+'">'+(pay?'建单成功':state(o))+'</b>';
   const tag = detail?'div':'a', href = detail?'':'href="#order/'+esc(o.id)+'"';
   return '<'+tag+' '+href+' class="ord-row"><div><strong>'+esc(o.title||'活动券')+'</strong><p>'+esc(o.shopName||'')+' · '+esc(o.createdAt?.slice(0,19)||'时间待确认')+'</p><span>订单号 '+esc(o.id)+'</span></div><div>'+result+badge+'<p>'+(o.payValue==null?'':'券价 ¥'+(o.payValue/100).toFixed(2))+'</p>'+(detail?'':'<span>查看详情 ›</span>')+'</div></'+tag+'>';
 }
 window.renderOrders=async (root,id)=>{
   const {api,login}=window.np;
   root.className='ord';
   let timer, countdown, seq=0, filter='ALL', working=false, note='', retryExpiry=0;
   function startCountdown(){
     clearInterval(countdown);
     const display=root.querySelector('[data-expiry]');
     if(!display)return;
     const end=Date.parse(display.dataset.expiry);
     if(!Number.isFinite(end)){display.textContent='待确认';return}
     function tick(){
       if(!active()||!display.isConnected)return clearInterval(countdown);
       const left=Math.max(0,Math.ceil((end-Date.now())/1000));
       display.textContent=[Math.floor(left/60),left%60].map(n=>String(n).padStart(2,'0')).join(':');
       if(!left){
         clearInterval(countdown);
         root.querySelectorAll('[data-action]').forEach(b=>b.disabled=true);
         display.textContent='已到期，等待关单';
         if(!working&&retryExpiry<8){
           clearTimeout(timer);
           retryExpiry++;
           timer=setTimeout(()=>read(5),2000);
         }
       }
     }
     countdown=setInterval(tick,1000);
     tick();
   }
   const url='/voucher-order/history'+(id?'/'+id:'');
   const active=()=>root.isConnected;
   const buttons='<div class="ord-links"><a href="#sale">去抢券</a><a href="#orders">我的订单</a></div>';
   function signIn(msg){
     root.innerHTML='<div class="ord-box"><h2>我的订单</h2><p>'+esc(msg)+'</p><button id="ord-login">体验登录</button></div>';
     root.querySelector('button').onclick=async e=>{
       e.target.disabled=true;
       try {await login();if(active()) read(0)} catch(err){signIn(err.message)}
     };
   }
   function renderList(rows){
     const selected=rows.filter(o=>filter==='ALL'||filter===group(o));
     root.innerHTML='<div class="ord-title"><h1>我的订单</h1><button data-sync>刷新订单</button></div><p>当前体验账号最近 50 笔订单</p><div class="ord-filter">'+
       Object.entries(filters).map(([k,label])=>'<button data-filter="'+k+'" aria-pressed="'+(filter===k)+'">'+label+'</button>').join('')+'</div>'+
       (selected.length?selected.map(o=>card(o,false)).join(''):'<div class="ord-box">暂无相关订单　<a href="#sale">看看今日优惠 →</a></div>');
     root.querySelectorAll('[data-filter]').forEach(b=>b.onclick=()=>{filter=b.dataset.filter;renderList(rows)});
   }
   function renderDetail(o,more){
     const events=o.events||[];
     const desc={SUCCESS:'本次抢券已完成。体验券不扣款，不支持到店核销。',PENDING:more?'订单已受理，正在自动查询结果。':'订单仍在处理中，请稍后刷新。',FAILED:'订单未成功，请返回活动页查看其他优惠。'};
     root.innerHTML='<a href="#orders">‹ 我的订单</a><div class="ord-title"><h1>订单详情</h1><button data-sync>刷新状态</button></div>'+
       card(o,true)+actions(o)+'<p role="status" id="ord-status">'+esc(note||(payment(o)?'':desc[o.status]))+'</p><section class="ord-box"><h2>订单处理记录</h2>'+
       (events.length?'<ol>'+events.map(evt=>'<li data-event="'+esc(evt.type)+'"><time>'+esc(evt.time)+'</time><span>'+esc(evt.label)+'</span></li>').join('')+'</ol>':'<p>暂无处理记录。旧订单或已过保留期的订单可能只有最终状态。</p>')+
       '<small>记录按服务端采集时间排列，异步回执可能稍后到达。每笔最多展示最近 32 条，保留 7 天。</small></section>'+
       '<div class="ord-links"><a href="#sale">返回秒杀专区</a><a href="/experience.html?order='+esc(o.id)+'#sale">验证这笔订单 →</a></div>';
   }
   async function act(action){
     if(!id||working||!active()||!['pay','cancel'].includes(action))return;
     if(action==='cancel'){
       if(!await window.npConfirm('取消后库存会返还，本场活动不能再次抢券。确认取消这笔订单？','确认取消订单'))return;
       if(!active()||working||!root.querySelector('[data-action="cancel"]:enabled'))return;
     }
     working=true;
     clearTimeout(timer);
     clearInterval(countdown);
     ++seq;
     root.querySelectorAll('button').forEach(b=>b.disabled=true);
     root.querySelector('#ord-status').textContent='正在提交…';
     try {
       await api('/voucher-order/'+id+'/'+action,'POST');
       note='操作已提交，请以订单状态为准。';
     } catch(err) {
       note=err.message+'。请核对当前订单状态。';
     } finally {
       working=false;
       if(active())read(0);
     }
   }
   async function read(n){
     if(!active()||working)return;
     clearTimeout(timer);
     clearInterval(countdown);
     const run=++seq;
     if(!sessionStorage.getItem('nearperks.token'))return signIn('登录后可查看本次体验中的订单。');
     if(!n)root.innerHTML='<p role="status">正在查询订单…</p>';
     try {
       const result=await api(url);
       if(!active()||run!==seq)return;
       if(!id) {
         renderList(result||[]);
         if(n<12 && result?.some(o=>o.status==='PENDING'))timer=setTimeout(()=>read(n+1),2000);
         return;
       }
       const pending=result.status==='PENDING', events=result.events||[];
       const pay=payment(result), terminal=pay && pay!=='UNPAID';
       const has=type=>events.some(e=>e.type===type);
       const awaitingStock=['CANCELLED','CLOSED'].includes(pay) && (!result.stockReturned||!has('STOCK_RETURNED'));
       const awaitingPayment=terminal && !has(pay);
       const awaitingOrder=n<4 && (!has('KAFKA_ACK')||!has('FINALIZED'));
       const more=pending ? n<15 : awaitingOrder || (n<8 && (awaitingStock||awaitingPayment));
       if(terminal)note='';
       renderDetail(result,more);
       if(more)timer=setTimeout(()=>read(n+1),pending?1500:1200);
       startCountdown();
     } catch(e){
       if(!active()||run!==seq)return;
       if(e.status===401)return signIn(e.message);
       root.innerHTML='<div class="ord-box"><p>'+esc(e.message)+'</p><button data-sync>重新查询</button></div>'+buttons;
     }
   }
   root.onclick=e=>{
     const button=e.target.closest('[data-action]');
     if(button)act(button.dataset.action);
     if(e.target.closest('[data-sync]')){note='';retryExpiry=0;read(0)}
   };
   read(0);
 };
})();