'use strict';
(() => {
  const $ = selector => document.querySelector(selector);
  const main = $('#main'), input = $('#search input'), tokenKey = 'nearperks.token';
  const html = value => String(value ?? '').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
  const money = cents => '¥'+(Number(cents)/100).toFixed(2).replace(/\.00$/,'');
  let serial=0, clock, offset=0, auth, buying=false, toastTimer, lastStock;
  const date = value => Date.parse(/T\d\d:\d\d:\d\d$/.test(value)?value+'+08:00':value);
  const now = () => Date.now()+offset;
  const stamp = value => String(value).replace('T',' ').slice(5,16);
  function message(text) {
    clearTimeout(toastTimer);
    $('#flash').hidden=false;
    $('#flash').textContent=text;
    toastTimer=setTimeout(()=>$('#flash').hidden=true,4200);
  }
  const menu=$('#accountMenu'), trigger=$('#login');
  const label=id=>'体验用户 '+(id%1000000000);
  function closeMenu(){
    menu.hidden=true;
    trigger.setAttribute('aria-expanded','false');
  }
  function updateLogin(){
    const user=guest.profile;
    trigger.textContent=user?label(user.id)+' ▾':'体验登录';
    trigger.disabled=!!auth || buying;
    if(!user)return closeMenu();
    $('#identities').innerHTML='<small>切换体验账号</small>'+user.ids.map(id=>
      '<button data-account="'+id+'"'+(id===user.id?' disabled aria-current="true"':'')+'>'+
      label(id)+(id===user.id?'　✓':'')+'</button>').join('');
    $('#addAccount').hidden=user.ids.length>=5;
  }
  function account(action,id){
    if(!auth) {
      auth=guest.run(action,id).finally(()=>{auth=null;updateLogin()});
      updateLogin();
    }
    return auth;
  }
  document.addEventListener('click',e=>{if(!e.target.closest('.account'))closeMenu()});
  document.addEventListener('keydown',e=>{if(e.key==='Escape'&&!menu.hidden){closeMenu();trigger.focus()}});
  menu.onclick=async e=>{
    const button=e.target.closest('button');
    closeMenu();
    if(!button||auth||buying)return;
    const action=button.id==='logout'?'logout':button.id==='addAccount'?'new':'switch';
    if(action==='logout'&&!await window.npConfirm('退出后将忘记本浏览器的全部体验账号，无法再打开这些账号的订单。确认退出？','确认退出'))return;
    try{
      await account(action,button.dataset.account);
      if(location.hash.startsWith('#order/'))history.replaceState(null,'','#orders');
      await route();
      message(guest.profile?'已切换至'+label(guest.profile.id):'已退出登录');
    }catch(err){message(err.message)}
  };
  async function api(path,method='GET',retry=false) {
    const token=sessionStorage.getItem(tokenKey);
    const ctl=new AbortController(), timer=setTimeout(()=>ctl.abort(),12000);
    try {
      const res=await fetch(path,{method,headers:token?{authorization:token}:{},cache:'no-store',signal:ctl.signal});
      if(res.status===401 && token===sessionStorage.getItem(tokenKey)){
        if(token && !path.startsWith('/demo/')){
          const previous=guest.profile?.id;
          const renewed=await account('resume');
          if(renewed && renewed!==token && previous===guest.profile?.id && !retry)
            return api(path,method,true);
        }
        guest.clear();
        updateLogin();
      }
      if(!res.ok){
        const msg={401:'登录已失效，请重新登录',429:'请求过于频繁，请稍后再试'}[res.status];
        throw Object.assign(new Error(msg || '请求失败（'+res.status+'）'),{status:res.status});
      }
      const result=await res.json();
      if(!result.success) throw new Error(result.errorMsg || '本次请求未完成');
      if(/^\/shop\/\d+$/.test(path)){
        const trace=res.headers.get('X-NearPerks-Path'), micros=res.headers.get('X-NearPerks-Micros');
        if(trace && micros) sessionStorage.setItem('nearperks.lastRead',JSON.stringify({id:path.split('/').pop(),path:trace.split(','),micros:Number(micros),time:Date.now()}));
      }
      return result.data;
    } catch(e) {
      if(e.name==='AbortError'||e instanceof TypeError) throw new Error('网络连接异常，请稍后重试');
      throw e;
    } finally {clearTimeout(timer)}
  }
  async function login() {
    return sessionStorage.getItem(tokenKey)||account('login');
  }
  window.np={api,login};
  trigger.onclick=async()=>{
    if(guest.profile){
      menu.hidden=!menu.hidden;
      trigger.setAttribute('aria-expanded',String(!menu.hidden));
      return;
    }
    try {await login();await route();message('体验登录成功')}
    catch(e){message(e.message)}
  };
  $('#search').onsubmit=e=>{
    e.preventDefault();
    const query=input.value.trim();
    const hash='#shops'+(query?'?q='+encodeURIComponent(query):'');
    if(location.hash===hash) route(); else location.hash=hash;
    input.blur();
  };

  const category=s=>s.category || (Number(s.typeId)===1?'餐饮':'休闲娱乐');
  const image=s=>'<img class="cover" loading="lazy" alt="" src="/images/'+Number(s.id)+'.jpg">';
  const score=s=>Number(s.score)>0?'★ '+(Number(s.score)/10).toFixed(1):'暂无评分';
  const price=s=>s.avgPrice?'人均 ¥'+Number(s.avgPrice):'';
  function phase(v) {
    if(Number(v.type)!==1) return 'ordinary';
    if(now()<date(v.beginTime)) return 'soon';
    if(now()>=date(v.endTime)||Number(v.stock)<=0) return 'ended';
    return 'live';
  }
  function remaining(ms) {
    const sec=Math.max(0,Math.ceil(ms/1000));
    const pad=n=>String(n).padStart(2,'0');
    return (sec>=86400?Math.floor(sec/86400)+'天 ':'')+[Math.floor(sec/3600)%24,Math.floor(sec/60)%60,sec%60].map(pad).join(':');
  }
  const timed=v=>'<time data-end="'+(phase(v)==='soon'?date(v.beginTime):date(v.endTime))+'"></time>';
  const byTime=(a,b)=>date(phase(a)==='soon'?a.beginTime:a.endTime)-date(phase(b)==='soon'?b.beginTime:b.endTime);
  const shopPath=s=>'#shop/'+Number(s.id);
  const catPath=c=>'#shops?category='+encodeURIComponent(c);
  const picked=(a,b)=>a===b?' aria-current="true"':'';
  const empty=msg=>'<div class="empty">'+msg+'</div>';
  const rowHead=(title,href,action)=>'<div class="row-head"><h2>'+title+'</h2><a href="'+href+'">'+action+'　›</a></div>';
  function shopCard(s,vouchers) {
    const v=vouchers.find(v=>String(s.id)===String(v.shopId)&&phase(v)==='live');
    return '<a class="shop-card" href="'+shopPath(s)+'"><div class="photo">'+image(s)+(v?'<b>限时券</b>':'')+'</div>'+
      '<div class="caption"><h3>'+html(s.name)+'</h3><div><strong>'+score(s)+'</strong><span>'+price(s)+'</span></div>'+
      '<p>'+html(category(s))+' · '+html(s.area||s.address||'到店消费')+'</p></div></a>';
  }
  function categories(shops,chosen='') {
    const labels=[...new Set(shops.map(category))];
    return '<div class="pills" aria-label="商铺分类">'+['',...labels].map(c=>'<a href="'+(c?catPath(c):'#shops')+'"'+picked(chosen,c)+'>'+html(c||'全部好店')+'</a>').join('')+'</div>';
  }
  function ownedLabel(order){
    if(order.status==='PENDING')return '查看进度';
    return ({UNPAID:'去支付',PAID:'已支付 · 查看',CANCELLED:'已取消 · 查看',CLOSED:'超时关闭 · 查看'})[order.paymentStatus]||'查看订单';
  }
  function card(v,shop,detail=false){
    const state=phase(v), stock=Math.max(0,Number(v.stock)||0);
    const capacity=Math.max(stock,Number(v.initialStock)||0);
    const button=v.order?'<a class="owned" href="#order/'+html(v.order.id)+'">'+
      (ownedLabel(v.order))+'</a>':state==='live'?'<button class="buy" data-buy="'+Number(v.id)+'">立即抢券</button>':'<span class="state">'+
      (state==='ordinary'?'普通券 · 仅展示':state==='soon'?'即将开抢':stock===0?'已抢完':'已结束')+'</span>';
    const status=state==='live'?'<div class="supply">'+(v.initialStock?'<progress aria-label="剩余库存" max="'+capacity+'" value="'+stock+'"></progress>':'')+'剩余 '+stock+' 张</div>':'';
    return '<article class="coupon" data-voucher="'+Number(v.id)+'">'+(!detail?'<a class="merchant" href="'+shopPath(shop)+'">'+image(shop)+'<span>'+html(shop.name)+'</span>›</a>':'')+
      '<h3>'+html(v.title)+'</h3><p>'+html(v.subTitle)+'</p><div class="cost"><div><strong>'+money(v.payValue)+'</strong> 抵 '+money(v.actualValue)+'</div>'+button+'</div>'+
      status+(state==='ordinary'?'':'<div class="dates">'+(state==='live'?'距结束 '+timed(v):state==='soon'?'距开抢 '+timed(v):'活动已结束')+'<span>'+html(stamp(v.beginTime))+' – '+html(stamp(v.endTime))+'</span></div>')+
      (v.rules?'<details><summary>使用规则</summary>'+html(v.rules).replace(/\\n/g,'<br>')+'</details>':'')+'</article>';
  }
  function home(shops,vouchers,map){
    const active=vouchers.filter(v=>phase(v)==='live').sort(byTime).slice(0,4);
    const list=shops.slice().sort((a,b)=>Number(b.score)-Number(a.score)).slice(0,6);
    const deals=active.map(v=>'<a class="pick" href="'+shopPath(map.get(String(v.shopId)))+'">'+image(map.get(String(v.shopId)))+
      '<div><h3>'+html(v.title)+'</h3><p>'+html(map.get(String(v.shopId)).name)+'</p><strong>'+money(v.payValue)+'</strong> 抵 '+money(v.actualValue)+'</div></a>').join('');
    return '<section class="banner"><div><small>NEARPERKS　/　邻之惠</small><h1>今天去哪儿吃？</h1><p>看看街坊常去的店，领张到店券。</p><a class="cta" href="#sale">限时抢券　→</a></div></section>'+
      categories(shops)+'<div class="browse"><section>'+rowHead('高分好店','#shops','全部店铺')+
      '<div class="grid" id="shopsGrid">'+list.map(s=>shopCard(s,vouchers)).join('')+'</div></section><aside>'+
      rowHead('正在秒杀','#sale','看全部')+(deals||empty('暂无进行中的活动'))+'</aside></div>';
  }
  function catalog(shops,vouchers,params) {
    const query=params.get('q')||'', selected=params.get('category')||'';
    input.value=query;
    const result=shops.filter(s=>(!selected||category(s)===selected)&&[s.name,s.address,s.area,category(s)].join(' ').toLowerCase().includes(query.toLowerCase()));
    return '<div class="row-head"><h1>'+(query?'“'+html(query)+'”的搜索结果':'附近好店')+'</h1><span>'+result.length+' 家店</span></div>'+
      categories(shops,selected)+(result.length?'<div id="shopsGrid" class="grid">'+result.map(s=>shopCard(s,vouchers)).join('')+'</div>':empty('没找到这家店，试试其他关键词。<br><a href="#shops">查看全部店铺</a>'));
  }
  function detail(shop,vouchers) {
    const priority={live:0,soon:1,ordinary:2,ended:3};
    const list=vouchers.filter(v=>String(v.shopId)===String(shop.id)).sort((a,b)=>priority[phase(a)]-priority[phase(b)]);
    return '<a href="#shops" class="back">‹　全部店铺</a><section class="detail">'+image(shop)+'<div><small>'+html(category(shop))+'</small><h1>'+html(shop.name)+'</h1>'+
      '<strong>'+score(shop)+'</strong>　'+price(shop)+'<p>地址　'+html(shop.address||'暂无')+'</p><p>营业　'+html(shop.openHours||'暂无')+'</p></div></section>'+
      '<a class="trace-link" href="/experience.html#cache">查看本次查询记录 ›</a>'+rowHead('店内优惠','#sale','更多活动')+(list.length?'<div class="deals">'+list.map(v=>card(v,shop,true)).join('')+'</div>':empty('这家店暂时没有优惠券'));
  }
  function sale(vouchers,map,tab) {
    const groups={live:'正在抢购',soon:'即将开始',ended:'已结束'};
    if(!Object.hasOwn(groups,tab)) tab='live';
    const list=vouchers.filter(v=>phase(v)===tab).sort(byTime);
    return '<div class="row-head"><h1>限时秒杀</h1><button id="refresh">刷新库存</button></div><p class="subtitle">每人每场限领一张，抢券后 15 分钟内可模拟支付。取消或超时后不能再抢同一场次。</p>'+
      '<div class="pills">'+Object.keys(groups).map(t=>'<a data-tab="'+t+'" href="#sale?tab='+t+'"'+picked(tab,t)+'>'+groups[t]+'　'+vouchers.filter(v=>phase(v)===t).length+'</a>').join('')+'</div>'+
      (list.length?'<div class="deals">'+list.map(v=>card(v,map.get(String(v.shopId)))).join('')+'</div>':empty('暂无'+groups[tab]+'的活动'));
  }

  async function attachOrders(vouchers,current,attempt=0){
    if(!guest.profile)return;
    const rows=await api('/voucher-order/history');
    if(serial!==current)return;
    let pending=false;
    for(const v of vouchers){
      v.order=rows.find(o=>String(o.voucherId)===String(v.id) && ['SUCCESS','PENDING'].includes(o.status));
      pending ||= v.order?.status==='PENDING';
    }
    if(pending && attempt<12)setTimeout(async()=>{
      if(serial!==current||buying)return;
      try{
        await attachOrders(vouchers,current,attempt+1);
        if(serial!==current)return;
        for(const link of main.querySelectorAll('.owned')){
          const v=vouchers.find(v=>String(v.id)===link.closest('.coupon').dataset.voucher);
          if(!v?.order)return route(true);
          link.textContent=ownedLabel(v.order);
          link.href='#order/'+v.order.id;
        }
      }catch(e){if(current===serial)message(e.message)}
    },2000);
  }

  async function route(refresh=false){
    closeMenu();
    if(location.hash==='#cache') return location.replace('/experience.html#cache');
    const current=++serial, [path,search]=location.hash.slice(1).split('?');
    const params=new URLSearchParams(search), [page,id]=path.split('/');
    clearInterval(clock);

    input.value=params.get('q')||'';
    if(!refresh){
      clearTimeout(toastTimer);
      $('#flash').hidden=true;
      main.className='';
      main.replaceChildren();
      window.scrollTo(0,0);
    }
    const target={shop:'shops',order:'orders'}[page]||page||'home';
    document.querySelectorAll('.mast nav a').forEach(a=>{
      if(a.hash==='#'+target) a.setAttribute('aria-current','page');
      else a.removeAttribute('aria-current');
    });
    document.title=({shops:'附近好店',shop:'店铺详情',sale:'限时秒杀',orders:'我的订单',order:'订单详情'}[page]||'到店优惠')+' · 邻之惠 NearPerks';
    try {
      if(page==='order' && !/^\d{1,19}$/.test(id||'')) throw new Error('订单号无效');
      if(page==='order'||page==='orders'){
        const mount=document.createElement('div');
        main.append(mount);
        await window.renderOrders(mount,id||'');
        return;
      }
      main.className='market';
      if(!refresh) main.innerHTML=empty('正在加载…');
      const data=await api('/demo/catalog');
      if(serial!==current) return;
      offset=date(data.serverTime)-Date.now();
      const shops=data.shops, map=new Map(shops.map(s=>[String(s.id),s]));
      const vouchers=data.vouchers.filter(v=>map.has(String(v.shopId)));
      if(page==='sale'||page==='shop'){
        await attachOrders(page==='shop'?vouchers.filter(v=>String(v.shopId)===id):vouchers,current);
        if(serial!==current)return;
      }
      if(page==='shop'){
        if(!map.has(id)) throw new Error('找不到这家店铺');
        const shop=await api('/shop/'+id);
        if(serial!==current) return;
        sessionStorage.setItem('nearperks.shop',id);
        main.innerHTML=detail({...map.get(id),...shop},vouchers);
      } else if(page==='shops') main.innerHTML=catalog(shops,vouchers,params);
      else if(page==='sale') main.innerHTML=sale(vouchers,map,params.get('tab'));
      else main.innerHTML=home(shops,vouchers,map);
      const phases=vouchers.map(phase);
      function tick(){
        if(serial!==current)return;
        if(vouchers.some((v,i)=>phase(v)!==phases[i]))return route(true);
        main.querySelectorAll('time').forEach(c=>c.textContent=remaining(Number(c.dataset.end)-now()));
      }
      clock=setInterval(tick,1000);
      tick();
      const snapshot=JSON.stringify(vouchers.map(v=>[v.id,v.stock]));
      if(refresh==='manual') message((snapshot===lastStock?'库存无变化':'库存已更新')+' · '+new Date().toLocaleTimeString('zh-CN',{hour12:false}));
      lastStock=snapshot;
    } catch(e){
      if(serial!==current)return;
      if(refresh==='manual' && $('#refresh')){
        $('#refresh').disabled=false;
        $('#refresh').textContent='刷新库存';
        message('刷新失败，当前为上次结果。'+e.message);
        return;
      }
      main.className='market';
      main.innerHTML=empty(html(e.message)+'<br><button data-reload>重试</button>　<a href="#home">返回首页</a>');
    }
  }
  main.addEventListener('click',async e=>{
    if(e.target.closest('[data-reload]')) return route();
    if(e.target.closest('#refresh')){
      e.target.disabled=true;
      e.target.textContent='刷新中…';
      return route('manual');
    }
    const btn=e.target.closest('[data-buy]');
    if(!btn||buying||auth)return;
    buying=true;updateLogin();
    btn.disabled=true;
    btn.textContent='提交中…';
    const current=serial;
    try{
      await login();
      if(current!==serial)return;
      const orderId=await api('/voucher-order/seckill/'+btn.dataset.buy,'POST');
      if(typeof orderId!=='string'||!/^\d+$/.test(orderId)) throw new Error('请到我的订单确认提交结果');
      sessionStorage.setItem('nearperks.order',orderId);
      if(current===serial) location.hash='order/'+orderId;
      else message('已提交，请在我的订单中查看');
    } catch(e){
      message(e.message);
      btn.disabled=false;
      btn.textContent='立即抢券';
    } finally{buying=false;updateLogin()}
  });
  window.addEventListener('hashchange',()=>route());
  history.scrollRestoration='manual';
  window.addEventListener('pagehide',()=>{
    history.replaceState({...history.state,marketY:window.scrollY},'');
  });
  const restoreY=performance.getEntriesByType('navigation')[0]?.type==='back_forward' ? history.state?.marketY : 0;
  const entry=location.href;
  account('resume').catch(()=>{guest.clear();updateLogin()}).then(()=>route()).then(()=>{
    if(!restoreY || location.href!==entry)return;
    const restore=()=>{if(location.href===entry)window.scrollTo(0,restoreY)};
    requestAnimationFrame(restore);
    const photo=main.querySelector('.detail img');
    if(photo && !photo.complete)photo.addEventListener('load',restore,{once:true});
    if(document.readyState!=='complete')window.addEventListener('load',restore,{once:true});
  });
})();

