// 送る前に確かめるダイアログ（1 件だけを削除するボタンなど）。
// HTML に onclick・onsubmit を書かない（CSP の script-src 'self' で、HTML の中に書いたスクリプトは動かないため）。
//   form[data-confirm-submit="文"]    フォームを送る前に確かめる
//   button[data-confirm-click="文"]   そのボタンを押したときに確かめる（同じフォームのほかのボタンでは確かめない）
// 「キャンセル」なら送らない。ほかのスクリプト（attendance-changes.js の、保存していない出席の確認）より先に確かめるため、
// document で、イベントが下りてくるとき（capture）に受ける
document.addEventListener('submit', (event) => {
  const message = event.target.dataset ? event.target.dataset.confirmSubmit : undefined;
  if (message && !window.confirm(message)) {
    event.preventDefault();
  }
}, true);

document.addEventListener('click', (event) => {
  const button = event.target.closest ? event.target.closest('button[data-confirm-click]') : null;
  if (button && !window.confirm(button.dataset.confirmClick)) {
    event.preventDefault();
  }
}, true);
