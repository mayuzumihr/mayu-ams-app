// 出席率リストで、結果を待つあいだ、カーソルを待ちの形（砂時計など。OS の形）にする（html の busy のクラス。app.css の html.busy）。
// - 「作成」：フォームに data-busy を付ける。送ったらクラスを付け、次の画面を読み込むと消える。
// - 結果のページ送り（「← 前へ」「次へ →」）の待ちは page-prefetch.js が同じクラスを付ける。
// - 「CSV でダウンロード」は、カーソルではなく、作っているあいだのダイアログを出す（csv-download.js）。
// 「戻る」でブラウザーが前の画面をそのまま出したとき（クラスが付いたまま）は外す
(() => {
  const root = document.documentElement;

  document.querySelectorAll('form[data-busy]').forEach((form) => {
    form.addEventListener('submit', (event) => {
      if (!event.defaultPrevented) {
        root.classList.add('busy');
      }
    });
  });

  window.addEventListener('pageshow', () => root.classList.remove('busy'));
})();
