// ログアウトしたあとに、同じブラウザーのほかの画面（タブ・ウィンドウ）に学生の情報などを残さない（2026-12-10。利用者の指示）。
// - 同じブラウザーの画面は 1 つのログイン（SESSION の cookie）を共有するので、1 つの画面でログアウトすると、ほかの画面のログインも切れる。
//   ただ、画面は操作するまでサーバーに問い合わせないので、表示が残っていた。
// - ログアウトのフォーム（action が /logout）を送るとき、BroadcastChannel でほかの画面に知らせる。
//   知らせを受けた画面は、GET /session に問い合わせ、ログインが切れていればログイン画面（/login）へ移る。
//   ログアウトのリクエストが終わる前に問い合わせることがあるので、少し間をおいて何回か問い合わせる。
//   古い画面からのログアウト（「ログアウトはまだ完了していません」）でログアウトしなかったときは、ログインしたままなので移らない。
// - タブに戻ってきたとき（visibilitychange・focus）と、「戻る」で表示したとき（pageshow）も問い合わせる（30 分・8 時間でログインが切れた画面も残さない）。
// - ログインしていれば 204。切れていればログイン画面へのリダイレクトなので、移らずに opaqueredirect で受ける。通信のエラーなどは何もしない。
(() => {
  const CHECK_URL = '/session';
  const LOGIN_URL = '/login';
  const CHANNEL = 'ams-session';
  // ほかの画面でログアウトを押したあと、問い合わせる時刻（ミリ秒）
  const AFTER_LOGOUT_MS = [300, 1000, 2500, 5000];
  // タブに戻ってきたときの問い合わせは、この間隔より短くは繰り返さない（focus と visibilitychange が続けて来るため）
  const MIN_INTERVAL_MS = 2000;

  let leaving = false;
  let checking = null;
  let checkedAt = 0;

  // ログインしているか（true・false）。分からないときは null
  async function loggedIn() {
    try {
      const response = await fetch(CHECK_URL, { cache: 'no-store', credentials: 'same-origin', redirect: 'manual' });
      if (response.status === 204) {
        return true;
      }
      if (response.type === 'opaqueredirect' || response.status === 401 || response.status === 403) {
        return false;
      }
      return null;
    } catch (e) {
      return null;
    }
  }

  async function check() {
    if (leaving) {
      return true;
    }
    if (!checking) {
      checking = loggedIn().finally(() => {
        checking = null;
        checkedAt = Date.now();
      });
    }
    const result = await checking;
    if (result === false && !leaving) {
      leaving = true;
      location.assign(LOGIN_URL);
    }
    return result !== false;
  }

  function checkWhenBack() {
    if (document.visibilityState === 'visible' && Date.now() - checkedAt >= MIN_INTERVAL_MS) {
      check();
    }
  }

  async function checkAfterLogout() {
    let waited = 0;
    for (const at of AFTER_LOGOUT_MS) {
      await new Promise((resolve) => setTimeout(resolve, at - waited));
      waited = at;
      if (!(await check())) {
        return;
      }
    }
  }

  const channel = 'BroadcastChannel' in window ? new BroadcastChannel(CHANNEL) : null;
  if (channel) {
    channel.addEventListener('message', (event) => {
      if (event.data === 'logout') {
        checkAfterLogout();
      }
    });
  }

  // ログアウトのフォーム（上部のメニュー・トップ画面のダイアログ）。送ったあとに、ほかの画面へ知らせる
  document.addEventListener('submit', (event) => {
    const form = event.target;
    if (!(form instanceof HTMLFormElement) || (form.getAttribute('method') || '').toLowerCase() !== 'post') {
      return;
    }
    if (new URL(form.action, location.href).pathname !== '/logout') {
      return;
    }
    // ほかのスクリプトが送るのを止めたときは知らせない（submit のほかの受け手が終わってから見る）
    setTimeout(() => {
      if (!event.defaultPrevented && channel) {
        channel.postMessage('logout');
      }
    }, 0);
  });

  document.addEventListener('visibilitychange', checkWhenBack);
  window.addEventListener('focus', checkWhenBack);
  window.addEventListener('pageshow', (event) => {
    if (event.persisted) {
      check();
    }
  });
})();
