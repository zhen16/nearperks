'use strict';
window.npConfirm=(message,label)=>new Promise(resolve=>{
  const dialog=document.createElement('dialog');
  dialog.className='np-dialog';
  dialog.setAttribute('aria-labelledby','confirmQuestion');
  dialog.innerHTML='<form method="dialog"><p id="confirmQuestion"></p><div><button id="confirmDismiss" value="back" autofocus>返回</button><button id="confirmAccept" value="accept"></button></div></form>';
  dialog.querySelector('p').textContent=message;
  dialog.querySelector('#confirmAccept').textContent=label;
  dialog.onclose=()=>{
    dialog.remove();
    resolve(dialog.returnValue==='accept');
  };
  document.body.append(dialog);
  dialog.showModal();
});
