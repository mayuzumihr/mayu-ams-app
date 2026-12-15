// 一覧の見出しの「削除」ボタン（form[data-bulk-delete]）。各行のチェックボックスは form 属性でこのフォームにつながる。
// 1 つも選んでいなければ送らず、選んでいれば data-confirm の文（{n} は選んだ数）で確かめてから送る。
document.querySelectorAll('form[data-bulk-delete]').forEach((form) => {
  form.addEventListener('submit', (event) => {
    const checked = [...form.elements].filter((e) => e.type === 'checkbox' && e.checked).length;
    if (checked === 0) {
      window.alert('削除するものを選んでください。');
      event.preventDefault();
      return;
    }
    const message = (form.dataset.confirm || '選んだ {n} 件を削除しますか？').replace('{n}', checked);
    if (!window.confirm(message)) {
      event.preventDefault();
    }
  });
});

// 見出しの「すべて選ぶ」（input[data-select-all] の値は削除のフォームの id）。
// 押すと、そのフォームにつながる行のチェックボックスをすべて付ける・外す。
// 行を 1 つずつ付け外ししたときは、すべて付いていれば付け、一部だけなら「一部」の表示にする
document.querySelectorAll('input[data-select-all]').forEach((all) => {
  const form = document.getElementById(all.dataset.selectAll);
  if (!form) {
    return;
  }
  const rows = () => [...form.elements].filter((e) => e.type === 'checkbox');
  const refresh = () => {
    const boxes = rows();
    const checked = boxes.filter((b) => b.checked).length;
    all.checked = boxes.length > 0 && checked === boxes.length;
    all.indeterminate = checked > 0 && checked < boxes.length;
  };
  // 削除できる行がない一覧では、押せないようにする
  all.disabled = rows().length === 0;
  all.addEventListener('change', () => {
    rows().forEach((b) => { b.checked = all.checked; });
    refresh();
  });
  rows().forEach((b) => b.addEventListener('change', refresh));
  // ブラウザーの「戻る」などで、前のチェックが残っているとき
  refresh();
});
