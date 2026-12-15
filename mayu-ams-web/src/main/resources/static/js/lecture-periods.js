// 講義の詳細の「実施日・時限」の追加。コマ数のプルダウンの選択肢を、選んだ時限と時限の最大番号
// （t_tenants.lecture_period_max_value。select の data-period-max）から 1〜（最大番号 − 時限 + 1）に絞る
// （例：最大 10・5 限なら 1〜6 コマ）。時限が空なら 1〜最大番号。選んでいたコマ数が範囲の外になったら、空（「コマ数」）に戻す。
// 選択肢の上限は使いやすさのためだけで、最後の時限が上限を超えないかはサーバーでも確かめる。
document.querySelectorAll('select[name="periodCount"][data-period-max]').forEach((count) => {
  const form = count.form;
  const periodNo = form && form.elements.namedItem('periodNo');
  const max = Number(count.dataset.periodMax);
  if (!periodNo || !Number.isInteger(max) || max < 1) {
    return;
  }
  const refresh = () => {
    const no = Number(periodNo.value);
    const limit = periodNo.value !== '' && Number.isInteger(no) && no >= 1 && no <= max ? max - no + 1 : max;
    const selected = count.value;
    // 先頭の「コマ数」（値が空）だけを残して作り直す
    while (count.options.length > 1) {
      count.remove(1);
    }
    for (let n = 1; n <= limit; n++) {
      count.add(new Option(n + ' コマ', String(n)));
    }
    count.value = selected !== '' && Number(selected) <= limit ? selected : '';
  };
  periodNo.addEventListener('change', refresh);
  refresh();
});
