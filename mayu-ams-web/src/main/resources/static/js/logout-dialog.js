// トップ画面のログアウトのダイアログ（?stale=logout。古くなった画面でログアウトを押したとき。StaleFormAccessDeniedHandler）。
// テンプレートでは open を付けて出している（スクリプトが動かなくても見える）ので、モーダルで開き直す
// （後ろの画面を押せないようにし、Esc で閉じられるようにする。閉じたら、ログインしたままこの画面を使える）。
// 再読み込み・「戻る」でもう一度出ないよう、アドレスから印（?stale=logout）を消す
// （ほかのスクリプトと名前がぶつからないよう、ブロックの中に置く）
{
  const dialog = document.getElementById('logout-dialog');
  if (dialog) {
    if (typeof dialog.showModal === 'function') {
      dialog.close();
      dialog.showModal();
    }
    history.replaceState(history.state, '', location.pathname);
  }
}
