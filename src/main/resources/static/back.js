'use strict';
(() => {
  const back = document.getElementById('goBack');
  back.addEventListener('click', () => {
    const from = document.referrer && new URL(document.referrer);
    if (from && from.origin === location.origin && history.length > 1) {
      history.back();
    } else {
      location.replace('/');
    }
  });
})();
