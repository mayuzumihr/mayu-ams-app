// 時限ごとの出席の画面。「全員を〇〇にする」と、「同じ日の別の時限にコピーして保存」の確認。
// 変えた欄の色・数と、保存しないで離れるときの確認は attendance-changes.js。
(() => {
  const form = document.querySelector('form[data-attendance-form]');
  if (!form) {
    return;
  }
  const cells = Array.from(form.querySelectorAll('select.status'));

  // 「全員を〇〇にする」：画面の選択を変えるだけで、保存は「この出席を保存する」で行う
  form.querySelectorAll('button.set-all').forEach((button) => {
    button.addEventListener('click', () => {
      cells.forEach((select) => { select.value = button.dataset.status; });
      form.dispatchEvent(new Event('change'));
    });
  });

  // 「コピーして保存」：コピーのボタンは保存と同じフォームにあり（formaction で …/copy に送る）、押したとき（送る前）に確かめる。
  // コピー先の決め方は 3 つ：選んだ時限（scope なし）・すべての時限（all）・これ以降の時限（after）。
  // all・after のコピー先はサーバーが決める。ここでは、ダイアログに出すために画面の時限から同じものを作る
  const box = form.querySelector('.copy-attendance');
  if (!box) {
    return;
  }
  const sourceLabel = box.dataset.source;
  const sourceNo = Number(box.dataset.sourceNo);
  const inputs = Array.from(box.querySelectorAll('input[name="targets"]'));
  const numbers = (list) => list.map((input) => `${input.value} 限`).join('・');

  // コピー先の欄を、決め方で絞る。なければ理由を返す
  const pick = (scope) => {
    if (scope === 'all') {
      return inputs;
    }
    if (scope === 'after') {
      const later = inputs.filter((input) => Number(input.value) > sourceNo);
      return later.length > 0 ? later : 'この日には、この時限より後の時限がありません。';
    }
    const checked = inputs.filter((input) => input.checked);
    return checked.length > 0 ? checked : 'コピー先の時限を選んでください。';
  };

  box.querySelectorAll('button.copy-button').forEach((button) => {
    button.addEventListener('click', (event) => {
      const targets = pick(button.name === 'scope' ? button.value : '');
      if (typeof targets === 'string') {
        event.preventDefault();
        alert(targets);
        return;
      }
      const lines = [
        `${sourceLabel} の出席を保存し、同じ日の ${numbers(targets)} にもコピーして保存します。`,
        `コピー先の出席は、${sourceLabel} と同じになるように上書きされます（ほかの日付の出席は変わりません）。`,
      ];
      const changed = cells.filter((select) => select.value !== select.dataset.original).length;
      if (changed > 0) {
        lines.push(`画面で変えた ${changed} 名の出席も、保存してからコピーします。`);
      }
      lines.push('', '本当に実行しますか？');
      if (!confirm(lines.join('\n'))) {
        event.preventDefault();
      }
    });
  });
})();
