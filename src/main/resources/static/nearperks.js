'use strict';
// Preserve the current tab's signed-in identity and last order after the rename.
for (const field of ['token', 'order']) {
  const previous = 'huigo.' + field, current = 'nearperks.' + field;
  const value = sessionStorage.getItem(previous);
  if (value !== null) {
    if (!sessionStorage.getItem(current)) sessionStorage.setItem(current, value);
    sessionStorage.removeItem(previous);
  }
}
const byId = id => document.getElementById(id);
const login = byId('login'), notice = byId('notice'), refresh = byId('refresh');
const tickets = byId('tickets'), number = byId('number'), progress = byId('progress');
let token = sessionStorage.getItem('nearperks.token');
const steps = [...document.querySelectorAll('#steps li')];
let busy = false, generation = 0, timer, receipt = null;
const repeat = byId('repeat'), comparison = byId('comparison'), proof = byId('receipt');

function controls() {
  steps[0].classList.toggle('done',!!token);
  repeat.disabled = busy;
  byId('quickPay').disabled=byId('quickCancel').disabled=busy;
  login.disabled = busy || !!token;
  login.textContent = token ? '已体验登录' : '体验登录';
  notice.hidden = !!token;
  notice.textContent = token ? '已登录，可选择秒杀券抢购。' : '点击抢券即可自动体验登录。';
  byId('query').disabled = number.disabled = busy;
  tickets.querySelectorAll('button').forEach(button => button.disabled = busy);
}

async function api(path, method = 'GET', retry=false) {
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 10000);
  const headers = token ? {authorization: token} : {};
  try {
    const response = await fetch(path, {method, headers, signal: controller.signal, cache:'no-store'});
    if (response.status === 401) {
      if (headers.authorization === token) {
        const user=guest.profile?.id;
        const renewed=retry?null:await guest.run('resume');
        if(renewed && renewed!==token && user===guest.profile?.id){
          token=renewed;
          return api(path,method,true);
        }
        token = null;
        guest.clear();
        sessionStorage.removeItem('nearperks.savedOrders');
        controls();
      }
      throw new Error('请重新体验登录');
    }
    if (response.status === 429) throw new Error('请求过于频繁，请稍后再试');
    if (!response.ok) throw new Error('请求失败（' + response.status + '）');
    const result = await response.json();
    if (!result.success) throw new Error(result.errorMsg || '请求失败');
    return result.data;
  } catch (error) {
    if (error.name === 'AbortError') throw new Error('请求超时');
    if (error instanceof TypeError) throw new Error('无法连接服务');
    if (error instanceof SyntaxError) throw new Error('服务返回格式异常');
    throw error;
  } finally {
    clearTimeout(timeout);
  }
}

function add(parent, tag, text) {
  const element = document.createElement(tag);
  element.textContent = text;
  parent.append(element);
  return element;
}

function yuan(cents) {
  return cents == null ? '待定' : '¥' + (Number(cents) / 100).toFixed(2);
}

const ownedTickets=new Map();
function renderVoucher(voucher) {
  const card = add(tickets, 'article', '');
  card.className = 'ticket';
  const detail = add(card, 'div', '');
  add(detail, 'b', voucher.title || '店铺代金券');
  if (voucher.subTitle) add(detail, 'p', voucher.subTitle);
  add(detail, 'span', yuan(voucher.payValue));
  add(detail, 'p', '可抵 ' + yuan(voucher.actualValue));
  if (voucher.rules) {
    const rules = add(detail, 'details', '');
    add(rules, 'summary', '使用规则');
    rules.append(voucher.rules.replace(/\\n/g, '\n'));
  }
  const action = add(card, 'aside', '');
  if (Number(voucher.type) !== 1) {
    add(action, 'p', '普通券\n仅展示');
    return;
  }
  if (voucher.beginTime && voucher.endTime) {
    add(detail, 'p', [voucher.beginTime, voucher.endTime].map(t => String(t).replace('T',' ')).join(' 至\n'));
  }
  if (voucher.endTime && Date.parse(voucher.endTime+'+08:00') <= Date.now()) {
    add(action,'p','活动已结束');
    return;
  }
  if (voucher.stock != null && Number(voucher.stock) <= 0) {
    add(action, 'p', '已抢完');
    return;
  }
  const actionButton = add(action, 'button', '立即抢券');
  actionButton.dataset.voucher = voucher.id;
  actionButton.onclick = () => {
    if (receipt && String(voucher.id) === receipt.voucherId) {
      repeat.focus({preventScroll:true});
      repeat.scrollIntoView({block:'center'});
      return;
    }
    const owned=ownedTickets.get(String(voucher.id));
    if(owned && token){
      stop();
      number.value=owned;
      query(owned,generation);
      progress.scrollIntoView({block:'center'});
      return;
    }
    submit(voucher.id);
  };
  add(action, 'p', voucher.stock == null ? '限时秒杀' : '剩余 ' + voucher.stock + ' 张');
  controls();
}

let previousList, refreshVersion = 0, shopVersion=0, currentShop=1, onlyVoucher='';
async function focusVoucher(id){
  const item=(await api('/demo/catalog')).vouchers.find(v=>String(v.id)===String(id));
  if(!receipt || receipt.voucherId!==String(id)) return;
  if(!item) {
    const history=await api('/voucher-order/history/'+receipt.orderId);
    if(!receipt || receipt.orderId!==history.id)return;
    ++refreshVersion;
    ++shopVersion;
    byId('name').textContent=history.shopName||'历史订单';
    byId('info').textContent=history.title||'';
    tickets.textContent='此场次已不在当前活动列表。';
    stockStatus.textContent='';
    refresh.hidden=true;
    return;
  }
  refresh.hidden=false;
  currentShop=item.shopId;
  onlyVoucher=currentShop===1?'':String(id);
  previousList=undefined;
  loadShop();
  load();
}
const stockStatus = byId('stockStatus');
async function load() {
  const version = ++refreshVersion;
  refresh.disabled = true;
  refresh.textContent = '刷新中…';
  stockStatus.dataset.error = 'false';
  stockStatus.classList.remove('flash');
  stockStatus.textContent = '正在查询库存…';
  try {
    let list = await api('/voucher/list/'+currentShop);
    if(onlyVoucher) list=list.filter(v=>String(v.id)===onlyVoucher);
    if (version !== refreshVersion) return;
    if (!Array.isArray(list)) throw new Error('优惠券数据异常');
    if (currentShop===1 && !receipt && !number.value && !list.some(v=>Number(v.type)===1 &&
        v.stock>0 && Date.parse(v.endTime+'+08:00')>Date.now() && Date.parse(v.beginTime+'+08:00')<=Date.now())) {
      const data=await api('/demo/catalog');
      if(version!==refreshVersion)return;
      const active=data.vouchers.find(v=>v.shopId!==1 && v.stock>0 &&
        v.beginTime<=data.serverTime && v.endTime>data.serverTime);
      if(active){
        onlyVoucher=String(active.id);
        currentShop=active.shopId;
        previousList=undefined;
        loadShop();
        return load();
      }
    }
    list.sort((a,b)=>Number(b.type)-Number(a.type));
    const time = new Date().toLocaleTimeString('zh-CN',{hour12:false});
    const sale = list.filter(v=>Number(v.type)===1);
    const old = (previousList || []).filter(v=>Number(v.type)===1);
    const changes = [];
    for (const item of sale) {
      const prev = old.find(v=>v.id===item.id);
      if (prev && prev.stock != null && item.stock != null && item.stock !== prev.stock)
        changes.push((sale.length>1 ? item.title+' ' : '')+prev.stock+' → '+item.stock+' 张');
    }
    let message = '库存已更新';
    if (!sale.length) message = '暂无秒杀券';
    else if (changes.length) message = '库存变化 '+changes.join('，');
    else if (previousList && sale.length===old.length &&
        sale.every(v=>v.stock != null && old.some(o=>o.id===v.id && o.stock===v.stock))) message='库存无变化';
    if (JSON.stringify(previousList)!==JSON.stringify(list)) {
      tickets.textContent = list.length ? '' : '暂无优惠券';
      list.forEach(renderVoucher);
      markTicket();
    }
    previousList = list;
    stockStatus.textContent = time+' · '+message;
    stockStatus.classList.add('flash');
  } catch (error) {
    if (version !== refreshVersion) return;
    stockStatus.dataset.error = 'true';
    stockStatus.textContent = '刷新失败，'+error.message+(previousList ? '。当前显示上次查询结果。' : '，请重试。');
    if (!previousList) tickets.textContent = '暂时无法加载优惠券';
  } finally {
    if (version === refreshVersion) {
      refresh.disabled = false;
      refresh.textContent = '刷新库存';
      if(stockStatus.dataset.error!=='true')saveSnapshot();
    }
  }
}

let loadedShop=0;
async function loadShop() {
  const v=++shopVersion;
  try {
    const shop = await api('/shop/'+currentShop);
    if(v!==shopVersion)return;
    byId('name').textContent = shop.name;
    byId('info').textContent = [shop.score != null && '★ '+shop.score/10,
      shop.avgPrice != null && '人均 ¥'+shop.avgPrice,shop.openHours,shop.address].filter(Boolean).join('  ·  ');
    loadedShop=currentShop;
    saveSnapshot();
  } catch (error) {
    if(v!==shopVersion)return;
    byId('name').textContent = '活动店铺加载失败';
    byId('info').textContent = error.message;
    const retry = add(byId('info'),'button','重试');
    retry.onclick = () => {retry.disabled=true; loadShop();};
  }
}

function markTicket() {
  for (const button of tickets.querySelectorAll('[data-voucher]')) {
    const known=receipt?.voucherId===button.dataset.voucher;
    button.textContent=known || (token && ownedTickets.has(button.dataset.voucher))?'前往核对':'立即抢券';
  }
}

async function readReceipt(id) {
  const data = await api('/demo/receipt/' + id);
  if (data?.orderId !== id || !data.voucherId || !Number.isInteger(data.count)) throw new Error('订单回执不完整');
  return data;
}

const paymentNames={UNPAID:'待支付',PAID:'已支付',CANCELLED:'已取消',CLOSED:'超时关闭'};
const payPanel=byId('paymentBox'), detailLink=byId('detailOrder'), actionNotice=byId('actionNotice');
let payTimer, paymentRequest=0, eventRequest=0;
function paymentView(data,attempt=0){
  clearTimeout(payTimer);
  ownedTickets.set(data.voucherId,data.orderId);
  const state=data.paymentStatus;
  const known=Object.hasOwn(paymentNames,state);
  show('订单 '+data.orderId+'\n建单成功',known?state:'SUCCESS');
  detailLink.hidden=false;
  detailLink.href='/#order/'+data.orderId;
  payPanel.hidden=!known;
  if(!known)return;
  add(progress,'b',paymentNames[state]);
  for(const item of payPanel.querySelectorAll('[data-step]')){
    if(item.dataset.step===state)item.setAttribute('aria-current','step');
    else item.removeAttribute('aria-current');
  }
  const waiting=state==='UNPAID', released=state==='CANCELLED'||state==='CLOSED';
  const end=Date.parse(data.expiresAt);
  const due=waiting && Number.isFinite(end) && end<=Date.now();
  byId('quickActions').hidden=!waiting || due;
  byId('payHint').textContent=released?
    (data.stockReturned?'库存已回补。':'正在确认库存回补。')+'本场已领过，不能再次抢券。':
    waiting?(due?'支付时间已到，正在确认关单状态。':Number.isFinite(end)?
      '请在 '+new Date(end).toLocaleString('zh-CN',{hour12:false})+' 前完成模拟支付。':'请在订单到期前完成模拟支付。'):
    '模拟支付已完成，未实际扣款。';
  if(attempt<10 && (waiting && Number.isFinite(end) || released && !data.stockReturned)){
    payTimer=setTimeout(()=>syncPayment(data.orderId,attempt+1),waiting&&!due?Math.min(end-Date.now()+300,2147483647):1800);
  }
}
async function syncPayment(id,attempt=0,force=false){
  if(!receipt || receipt.orderId!==id || !token)return;
  const seq=++paymentRequest,version=generation;
  try{
    const data=await readReceipt(id);
    if(seq!==paymentRequest || version!==generation || receipt?.orderId!==id)return;
    const changed=data.paymentStatus!==receipt.paymentStatus || data.stockReturned!==receipt.stockReturned;
    receipt=data;
    paymentView(data,attempt);
    if(data.paymentStatus && data.paymentStatus!=='UNPAID')actionNotice.textContent='';
    renderCheck(data);
    if(changed || force){
      if(!refresh.hidden && previousList?.some(v=>String(v.id)===data.voucherId))load();
      checkStatus();
      if(byId('logLink').open)loadOrderEvents();
    }
    saveSnapshot();
  }catch(error){
    if(seq!==paymentRequest || version!==generation)return;
    if(!token){stop();show('登录已失效，请重新登录。');return}
    actionNotice.textContent='状态更新失败，请手动查单。'+error.message;
    byId('quickActions').hidden=true;
  }
}
async function changePayment(action){
  if(busy || !token || receipt?.paymentStatus!=='UNPAID')return;
  const id=receipt.orderId;
  if(action==='cancel' && !await window.npConfirm('取消后库存将返还，本场不能再次抢券。确认取消这笔订单？','确认取消'))return;
  if(busy || receipt?.orderId!==id || receipt.paymentStatus!=='UNPAID')return;
  busy=true;
  controls();
  clearTimeout(payTimer);
  paymentRequest++;
  actionNotice.textContent='';
  try{
    await api('/voucher-order/'+id+'/'+action,'POST');
  }catch(e){
    actionNotice.textContent=e.message;
  }finally{
    if(token)await syncPayment(id,0,true);
    else {stop();show('登录已失效，请重新登录。')}
    busy=false;
    controls();
  }
}
byId('quickPay').onclick=()=>changePayment('pay');
byId('quickCancel').onclick=()=>changePayment('cancel');
window.addEventListener('pageshow',e=>{
  if(e.persisted && receipt && !busy)syncPayment(receipt.orderId);
});
document.addEventListener('visibilitychange',()=>{
  if(!document.hidden && receipt && !busy && receipt.paymentStatus==='UNPAID')syncPayment(receipt.orderId);
});

function renderCheck(data) {
  if (!data.returnedId) return;
  const same = data.orderId===data.returnedId && data.checkedCount===1;
  comparison.dataset.match = String(same);
  comparison.textContent = '上次核对 '+data.checkedAt+'\n首次 '+data.orderId+'\n再次 '+data.returnedId+
    '\n'+(same ? '两次订单号相同，数据库中只有 1 笔订单。' : '核对未通过，订单数为 '+data.checkedCount);
}

function saveSnapshot() {
  if (!token || !receipt || receipt.orderId!==number.value) return;
  try {
    const items=JSON.parse(sessionStorage.getItem('nearperks.savedOrders')||'[]');
    const item={receipt,time:Date.now()};
    if(loadedShop===currentShop && previousList?.some(v=>String(v.id)===receipt.voucherId) && !refresh.disabled && !refresh.hidden){
      Object.assign(item,{list:previousList,shop:currentShop,onlyVoucher,name:byId('name').textContent,
        info:byId('info').textContent,stock:stockStatus.textContent});
    }
    sessionStorage.setItem('nearperks.savedOrders', JSON.stringify([item,...items.filter(
      x=>x.receipt.orderId!==receipt.orderId)].slice(0,20)));
  } catch {} // The server receipt remains available if browser storage is full.
}
function restoreSnapshot(id) {
  let saved;
  try {saved=JSON.parse(sessionStorage.getItem('nearperks.savedOrders')||'[]')
    .find(x=>x.receipt.orderId===id && Date.now()-x.time<30*60*1000)} catch {}
  if(!saved)return false;
  receipt=saved.receipt;
  paymentView(receipt);
  byId('logLink').hidden=false;
  byId('logLink').dataset.order=id;
  proof.textContent='上次查单 · MySQL 已落库 · 本人该券 '+receipt.count+' 笔订单';
  proof.hidden=repeat.hidden=false;
  renderCheck(receipt);
  if(!saved.list)return false;
  currentShop=loadedShop=saved.shop;
  onlyVoucher=saved.onlyVoucher;
  previousList=saved.list;
  byId('name').textContent=saved.name;
  byId('info').textContent=saved.info;
  tickets.replaceChildren();
  previousList.forEach(renderVoucher);
  markTicket();
  stockStatus.textContent='上次库存 · '+saved.stock.replace(/^上次库存 · /,'');
  refresh.disabled=false;
  if(!receipt.paymentStatus || receipt.paymentStatus==='UNPAID' ||
      (['CANCELLED','CLOSED'].includes(receipt.paymentStatus) && !receipt.stockReturned))syncPayment(id);
  return true;
}


async function verify() {
  if (busy || !receipt || !token) return;
  const first = receipt;
  clearTimeout(payTimer);
  paymentRequest++;
  actionNotice.textContent='';
  busy = true;
  controls();
  repeat.textContent = '正在核对…';
  delete comparison.dataset.match;
  comparison.textContent = '正在重复提交同一张券…';
  try {
    const data = await api('/voucher-order/verify/'+first.orderId,'POST');
    if(data.orderId!==first.orderId || !data.returnedId)throw new Error('未取得核对结果');
    receipt=data;
    paymentView(data);
    if(first.paymentStatus!==data.paymentStatus || first.stockReturned!==data.stockReturned){
      if(!refresh.hidden)load();
      checkStatus();
    }
    if(byId('logLink').open)loadOrderEvents();
    renderCheck(data);
    saveSnapshot();
  } catch (e) {
    comparison.dataset.match = 'false';
    comparison.textContent = '未完成核对，' + e.message;
    if(token && receipt===first)paymentView(first);
    if (!token) { stop(); show('登录已过期，请重新登录后再试。'); }
  } finally {
    busy = false;
    repeat.textContent = '再次提交并核对订单';
    controls();
    if (matchMedia('(max-width:760px)').matches) comparison.scrollIntoView({block:'nearest'});
  }
}

function stop() {
  clearTimeout(payTimer);
  paymentRequest++;
  eventRequest++;
  payPanel.hidden=detailLink.hidden=true;
  actionNotice.textContent='';
  clearTimeout(timer);
  receipt = null;
  byId('logLink').open=false;
  proof.hidden = repeat.hidden = byId('logLink').hidden = true;
  delete comparison.dataset.match;
  comparison.textContent = '';
  markTicket();
  generation++;
}

function show(text, state = '') {
  steps[1].classList.toggle('done',text.startsWith('订单 '));
  steps[2].className = state === 'SUCCESS' || Object.hasOwn(paymentNames,state) ? 'done' : state === 'FAILED' ? 'failed' : '';
  progress.dataset.state = state;
  progress.textContent = text;
}

async function submit(id) {
  if (busy) return;
  if (id != null) {
    stop();
    show('正在准备抢券…');
    if (matchMedia('(max-width:760px)').matches) notice.closest('section').scrollIntoView({block:'center'});
  }
  busy = true;
  controls();
  try {
    if (!token) {
      notice.textContent = '正在体验登录…';
      const value = await guest.run('login');
      if (typeof value !== 'string' || !value) throw new Error('未取得登录凭证');
      sessionStorage.removeItem('nearperks.savedOrders');
      sessionStorage.setItem('nearperks.token', value);
      token = value;
    }
    if (id == null) return;
    show('正在提交抢券请求…');
    const orderId = await api('/voucher-order/seckill/' + id, 'POST');
    if (typeof orderId !== 'string' || !/^\d+$/.test(orderId)) throw new Error('订单号格式异常');
    number.value = orderId;
    sessionStorage.setItem('nearperks.order', orderId);
    query(orderId, generation);
  } catch (error) {
    show((id == null ? '登录未完成' : '未取得新订单号') + '，' + error.message);
  } finally {
    busy = false;
    controls();
  }
}

async function query(id, version, count = 1) {
  const prefix = '订单 ' + id + '\n';
  if (count === 1) show(prefix + '正在确认订单状态…');
  try {
    const order = await api('/voucher-order/' + id);
    if (version !== generation) return;
    byId('logLink').hidden=false;
    byId('logLink').dataset.order=id;
    if(byId('logLink').open) loadOrderEvents();
    switch (order?.status) {
      case 'SUCCESS':
        show(prefix + '建单成功', 'SUCCESS');
        try {
          const data = await readReceipt(id);
          if (version !== generation) return;
          receipt = data;
          paymentView(data);
          if(byId('logLink').open)loadOrderEvents();
          checkStatus();
          renderCheck(data);
          sessionStorage.setItem('nearperks.order',id);
          if(data.voucherId!=='101' || currentShop!==1 || refresh.hidden)focusVoucher(data.voucherId).catch(()=>{if(!previousList){loadShop();load();}});
          else {loadShop(); load();}
          proof.textContent = 'MySQL 已落库 · 本人该券 ' + data.count + ' 笔订单';
          proof.hidden = repeat.hidden = false;
          markTicket();
          saveSnapshot();
        } catch (error) {
          if (version !== generation) return;
          proof.hidden = false;
          proof.textContent = '暂未核对数据库记录，' + error.message + '。可手动查单重试。';
        }
        return;
      case 'FAILED':
        show(prefix + (order.errorMsg || '抢券失败'), 'FAILED');
        return;
      case 'PENDING':
        if (count >= 15) {
          show(prefix + '仍在处理中，已暂停自动查询。请稍后手动查单。');
          return;
        }
        show(prefix + '处理中，每 2 秒自动查询一次（' + count + '/15）');
        timer = setTimeout(() => query(id, version, count + 1), 2000);
        return;
      default:
        throw new Error('未知订单状态');
    }
  } catch (error) {
    if (version === generation) show(prefix + error.message + '，请稍后手动查单。');
  }
}

repeat.onclick = verify;
login.onclick = () => submit();
refresh.onclick = load;
number.oninput = () => {
  stop();
  show('输入订单号后点击查单。');
};
number.form.onsubmit = event => {
  event.preventDefault();
  stop();
  if (!token) return show('请先点击“体验登录”。');
  query(number.value, generation);
};
busy=true;
controls();
guest.run('resume').then(value=>{
  token=value;
  busy=false;
  const selectedOrder = new URLSearchParams(location.search).get('order');
  number.value = /^\d+$/.test(selectedOrder) ? selectedOrder : (sessionStorage.getItem('nearperks.order') || '');
  controls();
  if (number.value && token) {
    if(!restoreSnapshot(number.value))query(number.value,generation).finally(()=>{
      if(!receipt && !previousList){loadShop();load();}
    });
  } else {
    loadShop();
    load();
    if(token)api('/voucher-order/history').then(rows=>{
      if(token!==value)return;
      for(const row of rows)if(row.status==='SUCCESS')ownedTickets.set(String(row.voucherId),row.id);
      markTicket();
    }).catch(()=>{}); // The reservation script still enforces ownership.
  }
}).catch(()=>{
  busy=false;
  token=null;
  controls();
  show('暂时无法恢复体验账号，请重新登录。');
  loadShop();load();
});

const sample = byId('sample'), reads = byId('reads'), hint = byId('hint');
const shops = byId('shops'), next = byId('nextShop'), totals = byId('totals');
const natural = byId('natural'), compare = byId('compare');
let comparisonMode = false, running = false;

function prepare() {
  totals.hidden = true;
  reads.replaceChildren();
  natural.setAttribute('aria-pressed', String(!comparisonMode));
  compare.setAttribute('aria-pressed', String(comparisonMode));
  sample.textContent = comparisonMode ? '开始分层对照' : '连续查询 3 次';
  byId('explain').textContent = comparisonMode
    ? '分别从数据库、共享缓存、本地缓存开始查询。前面的层会主动跳过，未命中时仍会向下读取。'
    : '连续读取同一家店，命中缓存后停止。';
  hint.textContent = '';
}
function lockCache(value) {
  running = value;
  natural.disabled = compare.disabled = sample.disabled = shops.disabled = value;
  next.disabled = value || shops.length < 2;
}
async function catalog() {
  lockCache(true);
  try {
    const results = (await api('/demo/catalog')).shops;
    if (!results.length) throw new Error('没有可用的体验店铺');
    shops.replaceChildren(...results.map(store => new Option(store.name,store.id)));
    shops.selectedIndex = Math.min(1,shops.length-1);
    const last = sessionStorage.getItem('nearperks.shop');
    if(results.some(x=>String(x.id)===last)) shops.value=last;
    try {
      const info=JSON.parse(sessionStorage.getItem('nearperks.lastRead'));
      const store=results.find(x=>String(x.id)===info?.id);
      if(store && info.id===last){
        byId('lastRead').textContent='最近浏览 · '+store.name+'　'+new Date(info.time).toLocaleTimeString('zh-CN')+
          '　'+info.path.join(' → ')+'　'+(info.micros/1000).toFixed(3)+' ms';
        byId('lastRead').hidden=false;
      }
    }catch{}
    prepare();
    lockCache(false);
  } catch (error) {
    shops.replaceChildren(new Option('店铺加载失败',''));
    hint.textContent = error.message;
    sample.disabled = running = false;
    sample.textContent = '重新获取店铺';
  }
}
shops.onchange = prepare;
next.onclick = () => {
  shops.selectedIndex = (shops.selectedIndex + 1) % shops.length;
  prepare();
};
natural.onclick = () => { comparisonMode = false; prepare(); };
compare.onclick = () => { comparisonMode = true; prepare(); };
const layers = ['Caffeine','Redis','MySQL'];
function addSample(index, result, mode) {
  const row = add(reads,'div','');
  add(row,'span',mode === 'auto' ? '第 '+(index+1)+' 次' : ['直查','单级','二级'][index]);
  if (result.error) {
    add(row,'span',result.error).className='read-error';
    return;
  }
  const path = result.path, source = path[path.length-1];
  for (const layer of layers) {
    const hit = layer === source;
    const text = hit ? (layer === 'MySQL' ? '回源' : '命中') : path.includes(layer) ? '未命中' : '跳过';
    add(row,hit ? 'b' : 'span',text).className = hit ? 'hit' : path.includes(layer) ? 'miss' : 'skip';
  }
  add(row,'span',(result.micros/1000).toFixed(3)+' ms');
}
sample.onclick = async () => {
  if (running) return;
  if (!shops.value) return catalog();
  prepare();
  lockCache(true);
  const plan = comparisonMode ? ['db','redis','local'] : ['auto','auto','auto'];
  const counts = [0,0,0];
  try {
    for (const [index,mode] of plan.entries()) {
      sample.textContent = '读取中 ' + (index+1) + ' / 3';
      try {
        const result = await api('/demo/shop-read?shopId='+shops.value+'&start='+mode);
        if (!Array.isArray(result.path) || !result.path.length || !result.path.every(v=>layers.includes(v)) ||
            !Number.isFinite(result.micros)) throw new Error('读取记录不完整');
        counts[layers.indexOf(result.path[result.path.length-1])]++;
        addSample(index,result,mode);
      } catch (error) {
        addSample(index,{error:error.message},mode);
      }
    }
    const ok = counts.reduce((a,b)=>a+b,0);
    totals.replaceChildren();
    counts.forEach((n,i)=>{
      const box=add(totals,'span',layers[i]+(i===2?' 回源':' 命中'));
      add(box,'strong',n+' 次');
    });
    totals.hidden = !ok;
    const message = ok<3 ? '有查询未完成，请检查上表后重试。' :
      comparisonMode ? '直查主动访问数据库。对照另外两行，看看缓存省去了哪些访问。' :
      counts[0]===3 ? '三次都从本地读取，无需访问 Redis 或数据库。切换到「分层对照」查看其他路径。' :
      '本次有 '+(ok-counts[2])+' 次从缓存读出，'+counts[2]+' 次访问数据库。';
    hint.textContent = '成功 '+ok+' / 3 · '+message;
  } finally {
    lockCache(false);
    sample.textContent = comparisonMode ? '再次对照' : '再查 3 次';
  }
};
catalog();

const monitor=byId('monitor'),health=byId('health');
let statusRequest=0;
async function checkStatus(){
  const request=++statusRequest;
  monitor.disabled=true;
  try{
    const state=await api('/demo/status');
    if(request!==statusRequest)return;
    health.replaceChildren();
    for(const [title,value,ok,description] of [
      ['MySQL',state.database?'查询正常':'查询失败',state.database],
      ['Redis',state.redis?'读取正常':'读取失败',state.redis],
      ['Caffeine 本地缓存',state.localSize+' 条',true],
      ['Kafka 订单监听器',state.consumer?'运行中':'未运行',state.consumer],
      ['异常待核对',state.alerts==null?'暂不可用':state.alerts+' 笔',state.alerts===0],
      ['异步在途订单',state.pending==null?'暂不可用':state.pending+' 笔',state.pending!=null,'等待投递 Kafka 或落库确认，通常为 0。'],
      ['当前待支付',state.unpaid==null?'暂不可用':state.unpaid+' 笔',state.unpaid!=null,'已建单，15 分钟内未支付将自动关闭。']
    ]){
      const box=add(health,'div',title);
      add(box,'strong',value).className=ok?'':'bad';
      if(description)add(box,'small',description);
    }
    byId('stamp').textContent='更新于 '+new Date().toLocaleTimeString('zh-CN')+' · 统计范围为全部体验账号。';
  }catch(e){if(request!==statusRequest)return;health.textContent=e.message;byId('stamp').textContent='';}
  finally{if(request===statusRequest)monitor.disabled=false}
}
monitor.onclick=checkStatus;
checkStatus();

async function loadOrderEvents(attempt=0){
  const request=++eventRequest;
  const log=byId('logLink'), box=byId('logEvents'), id=log.dataset.order;
  const version=generation;
  if (!log.open || !id) return;
  if(!attempt)box.textContent='正在读取…';
  try {
    const data=await api('/voucher-order/history/'+id);
    if (request!==eventRequest || version!==generation || !log.open) return;
    box.textContent=data.events?.length?'':'暂无处理记录';
    for (const event of data.events||[]) add(box,'p',event.time+'\n'+event.label);
    const expected=data.stockReturned?'STOCK_RETURNED':data.paymentStatus;
    if(attempt<6 && expected && expected!=='UNPAID' && !data.events?.some(e=>e.type===expected)){
      setTimeout(()=>{if(request===eventRequest && version===generation && log.open)loadOrderEvents(attempt+1)},600);
    }
  } catch(error) {
    if (version===generation && request===eventRequest) box.textContent=error.message;
  }
}
byId('logLink').ontoggle=()=>loadOrderEvents();
