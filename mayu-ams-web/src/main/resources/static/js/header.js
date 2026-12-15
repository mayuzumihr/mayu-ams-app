// 上部のメニューで、今いる画面のリンクに印（aria-current="page"）を付ける。色は app.css の .header .nav
// 例：/lectures/KCD5CD1091 を開いているときは「講義」。いちばん長く一致するリンクを選ぶ（/settings/attributes/tree は「属性」）
(() => {
  const path = location.pathname;
  let best = null;
  document.querySelectorAll('.header .nav > a, .header .nav > .menu > a').forEach((link) => {
    const href = new URL(link.href).pathname;
    if (href !== '/' && (path === href || path.startsWith(href + '/'))) {
      if (!best || href.length > new URL(best.href).pathname.length) {
        best = link;
      }
    }
  });
  if (best) {
    best.setAttribute('aria-current', 'page');
  }
})();
