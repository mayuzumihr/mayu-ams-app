// 出席率リストの表の上の横のスクロールバー（div[data-scroll-top]。すぐ下の .table-scroll と組にする）。
// 中の div を表と同じ幅にし、どちらのスクロールバーを動かしても、もう片方を同じ位置にする。表が横にはみ出さないときは隠す。
// 前後のページを先に読んだときは結果（#rate-result）ごと入れ替わるので、入れ替わったら新しい組を用意し直す。
// 表の幅が変わったとき（ウインドウの幅を変えたなど）は、ResizeObserver で幅を合わせ直す
(() => {
  const setUp = (top) => {
    const below = top.nextElementSibling;
    if (!below || !below.classList.contains('table-scroll')) {
      return;
    }
    top.dataset.scrollTop = 'ready';
    const spacer = top.firstElementChild;
    const fit = () => {
      spacer.style.width = `${below.scrollWidth}px`;
      top.hidden = below.scrollWidth <= below.clientWidth;
      top.scrollLeft = below.scrollLeft;
    };
    // 片方を動かすと、もう片方の scroll も起きる。位置が同じなら何もしないので、行ったり来たりしない
    top.addEventListener('scroll', () => {
      if (below.scrollLeft !== top.scrollLeft) {
        below.scrollLeft = top.scrollLeft;
      }
    });
    below.addEventListener('scroll', () => {
      if (top.scrollLeft !== below.scrollLeft) {
        top.scrollLeft = below.scrollLeft;
      }
    });
    const observer = new ResizeObserver(fit);
    observer.observe(below);
    if (below.firstElementChild) {
      observer.observe(below.firstElementChild);
    }
    fit();
  };

  const setUpAll = () => document.querySelectorAll('div[data-scroll-top=""]').forEach(setUp);
  setUpAll();
  new MutationObserver(setUpAll).observe(document.body, { childList: true, subtree: true });
})();
