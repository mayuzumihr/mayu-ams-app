// 登録の 2 ページ目（講義・学生の属性）で、選んでいない属性があれば「登録」の前に確かめる。
// 「← 戻る」（formaction が別のボタン）では確かめない。
document.querySelectorAll('form[data-confirm-empty-attributes]').forEach((form) => {
  form.addEventListener('submit', (event) => {
    if (event.submitter && event.submitter.hasAttribute('formaction')) {
      return;
    }
    const empty = [...form.querySelectorAll('select[name^="attr_"]')].some((select) => !select.value);
    if (empty && !window.confirm('すべての属性が入力されていません。本当に登録しますか？')) {
      event.preventDefault();
    }
  });
});
