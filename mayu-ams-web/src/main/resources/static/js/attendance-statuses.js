// 出席区分の設定の画面のチェックボックス。サーバーも同じ決まりで保存しない（AttendanceStatusController.update・create）
// 1. 両方には付けられないフラグの組（出席と欠席、遅刻と早退）：片方にチェックを入れたら、もう片方のチェックを外す。
//      input[data-exclusive="組の名前"]
//    同じフォーム（一覧の行は form 属性でつないだフォーム）の、同じ組の名前のチェックボックスだけを外す。
document.addEventListener('change', (event) => {
  const box = event.target;
  if (!(box instanceof HTMLInputElement) || !box.checked || !box.dataset.exclusive || !box.form) {
    return;
  }
  for (const other of box.form.elements) {
    if (other !== box && other instanceof HTMLInputElement && other.dataset.exclusive === box.dataset.exclusive) {
      other.checked = false;
    }
  }
});

// 2. 外せないチェックボックス（未入力の区分の「未入力として数える」）：押せるが、外そうとしたらチェックを戻し、
//    理由を画面の上の赤字（p[data-status-error]。サーバーが保存しなかったときの理由と同じ場所）に出す。
//      input[data-locked="理由の文"]
//    click で止めるので、マウスでもキーボード（スペース）でもチェックは変わらず、change も起きない。
document.addEventListener('click', (event) => {
  const box = event.target;
  if (!(box instanceof HTMLInputElement) || !box.dataset.locked || box.checked) {
    return;
  }
  event.preventDefault();
  const error = document.querySelector('[data-status-error]');
  if (!error) {
    return;
  }
  error.textContent = box.dataset.locked;
  error.hidden = false;
  error.scrollIntoView({ block: 'nearest' });
});
