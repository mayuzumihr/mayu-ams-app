// 属性の木に沿って、上の段で選んだものに合う選択肢だけを出す。
//   select の data-tree-level：木の段（0 が最上位）
//   option の data-parents   ：その値の親ノードコード（空白区切り。例 "G"、"G-GITC"）。最上位の値は空
// ノードコードは選択肢コードを "-" でつないだ経路なので、選んだ上の段の値がすべて親の経路に含まれれば合う。
// 講義一覧の絞り込み（form.filter）と、属性の入力（form.attribute-form）で使う。
// 表示を絞るだけで、条件の判定はサーバーで行う。
// 画面を開いたときに選ばれている値（今の値）は、木に合わなくても隠さず、「（なし）」に戻さない
// （属性の木からノードが消えたときなどに、今の値を画面で黙って消さないため）。選び直したあとは、木に合うものだけを出す。
document.querySelectorAll('form.filter, form.attribute-form').forEach((form) => {
  const selects = [...form.querySelectorAll('select[data-tree-level]')]
    .sort((a, b) => Number(a.dataset.treeLevel) - Number(b.dataset.treeLevel));
  if (selects.length === 0) {
    return;
  }

  const refresh = (initial) => {
    const chosen = [];
    selects.forEach((select) => {
      for (const option of select.options) {
        if (!option.value) {
          continue;
        }
        const parents = (option.dataset.parents || '').split(' ').filter(Boolean);
        const fits = (initial && option.selected) || parents.length === 0
          || parents.some((parent) => chosen.every((code) => parent.split('-').includes(code)));
        option.hidden = !fits;
        option.disabled = !fits;
      }
      if (select.selectedOptions.length > 0 && select.selectedOptions[0].disabled) {
        select.value = '';
      }
      if (select.value) {
        chosen.push(select.value);
      }
    });
  };

  selects.forEach((select) => select.addEventListener('change', () => refresh(false)));
  refresh(true);
});
