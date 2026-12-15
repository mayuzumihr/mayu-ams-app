// 役割の設定：「講義担当者を操作できる」をチェックしたとき、担当以外の講義を変えられない権限レベル（4〜6）なら、ダイアログで確かめる。
// 「キャンセル」ならチェックを外す。保存したときのメッセージの注意（RoleSettingController.instructorManageNote）は今までどおり出る。
//   input[data-manage-confirm="文"][data-manage-confirm-above="3"]
// 権限レベルは、同じフォーム（一覧の行は form 属性でつないだフォーム）の permissionLevel のプルダウンから読む。
// 境目の値はサーバーが入れる（Role.maxLevel(ALL_LECTURES_EDIT)。レベルの値をここに書かない）
document.addEventListener('change', (event) => {
  const box = event.target;
  if (!(box instanceof HTMLInputElement) || !box.checked || !box.dataset.manageConfirm || !box.form) {
    return;
  }
  const level = box.form.elements.namedItem('permissionLevel');
  const above = Number(box.dataset.manageConfirmAbove);
  if (level && Number(level.value) > above && !window.confirm(box.dataset.manageConfirm)) {
    box.checked = false;
  }
});
