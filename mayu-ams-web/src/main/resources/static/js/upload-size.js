// CSV ファイルのアップロードの 1 ページ目で、大きすぎるファイルを送る前に止める。
// 10 MB を超えるファイルは Tomcat が 413 を返し、エラーを画面に出せないため（画像・動画などを間違えて選んだとき）。
// 上限と文はフォームの data-max-bytes・data-too-large（サーバーの CsvUpload と同じ）。サーバーのチェックは今までどおり
// ファイルを選び直したら、前のファイルについてサーバーが出したエラー（[data-file-error]）も消す（2026-12-10）
document.querySelectorAll('form[data-max-bytes]').forEach((form) => {
  const max = Number(form.dataset.maxBytes);
  const input = form.querySelector('input[type="file"]');
  const error = form.querySelector('[data-size-error]');
  if (!input || !error || !max) {
    return;
  }
  const tooLarge = () => input.files.length > 0 && input.files[0].size > max;
  const check = () => {
    if (tooLarge()) {
      // 選んだファイルは外す（そのまま「次へ」を押しても送らない）
      error.textContent = form.dataset.tooLarge;
      error.hidden = false;
      input.value = '';
      return false;
    }
    // ファイルを選び直したときだけ、前のエラーを消す（大きすぎて外したあとは、エラーを残したまま）
    if (input.files.length > 0) {
      error.hidden = true;
    }
    return true;
  };
  input.addEventListener('change', () => {
    if (input.files.length > 0) {
      document.querySelectorAll('[data-file-error]').forEach((e) => { e.hidden = true; });
    }
    check();
  });
  form.addEventListener('submit', (event) => {
    if (!check()) {
      event.preventDefault();
    }
  });
});
