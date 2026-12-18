'use strict';
const el = id => document.getElementById(id);
const routes = el('routes').querySelectorAll('button');
routes.forEach(button => {
  button.onclick = () => {
    routes.forEach(item => {
      item.setAttribute('aria-pressed', String(button === item));
      el(item.getAttribute('aria-controls')).hidden = button !== item;
    });
  };
});
