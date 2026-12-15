// 時限ごとの出席の画面。画面で変えて、まだ保存していない出席を扱う（出席の一覧は、2026-11-26 から attendance-grid.js が自分で扱う）。
// ・変えた欄（data-original と違う区分の欄）のマスに色を付け、変えた数を保存のボタンの右（.changed-count。いくつあってもよい）に出す
// ・保存しないで画面を離れるときに確かめる
// ・フォームに data-changed-only があれば、変えた欄だけを送る（送る欄の数を少なくする。今は使っている画面はない）
// 欄の値をスクリプトで変えたときは、フォームに change のイベントを送ると、色と数を直す。
(() => {
  const form = document.querySelector('form[data-attendance-form]');
  if (!form) {
    return;
  }
  const cells = Array.from(form.querySelectorAll('select.status'));
  const counters = form.querySelectorAll('.changed-count');
  // 数の単位（時限ごとの画面は「名」、出席の一覧は「件」）
  const unit = form.dataset.unit;
  const changedOnly = form.dataset.changedOnly !== undefined;
  let submitting = false;

  // 変えた欄に色を付け、変えた数を出す
  const refresh = () => {
    let changed = 0;
    cells.forEach((select) => {
      const isChanged = select.value !== select.dataset.original;
      select.closest('td').classList.toggle('changed', isChanged);
      if (isChanged) {
        changed++;
      }
    });
    const text = changed > 0 ? `${changed} ${unit}を変更（まだ保存していません）` : '';
    counters.forEach((counter) => { counter.textContent = text; });
    return changed;
  };

  // 欄を変えたとき（欄の change はフォームまで伝わる）
  form.addEventListener('change', refresh);

  form.addEventListener('submit', () => {
    submitting = true;
    if (changedOnly) {
      cells.forEach((select) => {
        select.disabled = select.value === select.dataset.original;
      });
    }
  });

  // 画面の出席がいらなくなるフォーム（時限の削除）は、送るときに確かめない
  document.addEventListener('submit', (event) => {
    if (event.target.dataset.discardsAttendance !== undefined && !event.defaultPrevented) {
      submitting = true;
    }
  });

  // 保存しないで画面を離れるときに確かめる
  window.addEventListener('beforeunload', (event) => {
    if (!submitting && refresh() > 0) {
      event.preventDefault();
    }
  });

  // 開いたときと、戻るボタンで戻ったとき（送るときに止めた欄を元に戻す）
  window.addEventListener('pageshow', () => {
    submitting = false;
    cells.forEach((select) => { select.disabled = false; });
    refresh();
  });
  refresh();
})();
