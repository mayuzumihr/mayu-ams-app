// 一覧の 1 ページの行数（表の右上の「表示する行数」。fragments/layout の pageSize）を選んだら、その行数の一覧に移る。
// 選択肢の値は、サーバーが作った、今の条件のまま行数を変えた URL（Paging）。
// 出席率リストでは、前後のページを先に読んだときに結果（#rate-result）ごと入れ替わるので、document で受ける。
// 移るあいだは、カーソルを待ちの形（砂時計など。OS の形）にする（html の busy。app.css）。
// 「戻る」でブラウザーが前の画面をそのまま出したときは、待ちの形を外し、プルダウンを画面の行数（selected の選択肢）に戻す
(() => {
  const root = document.documentElement;
  document.addEventListener('change', (event) => {
    const select = event.target.closest('select[data-page-size]');
    if (!select || !select.value) {
      return;
    }
    root.classList.add('busy');
    location.href = select.value;
  });
  window.addEventListener('pageshow', () => {
    root.classList.remove('busy');
    document.querySelectorAll('select[data-page-size]').forEach((select) => {
      const shown = Array.from(select.options).find((option) => option.defaultSelected);
      if (shown) {
        select.value = shown.value;
      }
    });
  });
})();
