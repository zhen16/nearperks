'use strict';
window.guest = (() => {
  const key='nearperks.token', owner='nearperks.owner', change='nearperks.accountChange';
  let profile=null, pending, version=localStorage.getItem(change);
  function clear() {
    for(const name of ['order','savedOrders','owner','token']) sessionStorage.removeItem('nearperks.'+name);
    profile=null;
  }
  async function request(action,id) {
    const old=sessionStorage.getItem(key);
    const headers={'X-NearPerks-Client':'browser'};
    if(old)headers.authorization=old;
    const url='/demo/account?'+new URLSearchParams(id?{action,id}:{action});
    const res=await fetch(url,{method:'POST',headers,cache:'no-store',signal:AbortSignal.timeout(10000)});
    if(!res.ok)throw new Error('账号服务暂不可用');
    const {success,data,errorMsg}=await res.json();
    if(!success)throw new Error(errorMsg||'账号操作失败');
    if(!data) clear();
    else {
      if(!data.token || !data.ids.includes(data.id))throw new Error('登录信息不完整');
      const previous=sessionStorage.getItem(owner);
      if(previous && previous!==String(data.id)) clear();
      profile=data;
      sessionStorage.setItem(owner,data.id);
      sessionStorage.setItem(key,data.token);
    }
    if(action!=='resume'){
      version=Date.now().toString();
      localStorage.setItem(change,version);
    }
    return data?.token;
  }
  function run(action,id) {
    if(pending)return pending;
    pending=request(action,id).finally(()=>pending=null);
    return pending;
  }
  addEventListener('storage',e=>{if(e.key===change)location.reload()});
  addEventListener('pageshow',e=>{
    if(e.persisted && (version!==localStorage.getItem(change) || profile?.token!==(sessionStorage.getItem(key)||undefined))) location.reload();
  });
  return {run,clear,get profile(){return profile}};
})();
