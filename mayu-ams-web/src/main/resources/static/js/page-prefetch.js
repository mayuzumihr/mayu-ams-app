// 出席率リストの結果のページ送り（「← 前へ」「次へ →」）で、前後のページを先に読んでおき、押したときにすぐ出す。
// ページを出したら、前後のページの HTML を裏で読む（fetch）。ボタンを押したら、読んだページの結果（#rate-result。件数・ページ送り・表）だけで
// 今の結果を入れ替え、アドレスも変える（history.pushState）。条件の欄はどのページも同じなので、そのまま残す（CSS・スクリプトも読み直さない）。
// 画面は no-store なので、ブラウザーの先読み（link rel="prefetch"）は使えない。そのため JavaScript で HTML を持つ。
// 読み終わる前に押したときは、読んでいる途中のものを待つ（同じページを 2 回読まない）。
// 読めなかったとき（ログインが切れてログイン画面に移ったとき・エラー・結果のない画面）と、読んでから 5 分を過ぎたときは、ふつうに移る。
// 入れ替えたあとに「戻る」「進む」を押したときは、そのアドレスを読み直す。
// 入れ替えたときは、前の CSV のメッセージ（data-csv-message。rate.html）も消す（ふつうに移ったときは、もう出ないため）。
// 押してから結果が出るまで（読み終わるのを待つあいだ・ふつうに移るとき）は、カーソルを待ちの形（砂時計など。OS の形）にする
// （html の busy。app.css。ふつうに移ったときは、次の画面を読み込むと消える。「戻る」で出た画面では busy-cursor.js が外す）
(() => {
  const MAX_AGE_MS = 5 * 60 * 1000;
  const loaded = new Map();
  const root = document.documentElement;

  // 読んだページの結果（#rate-result）。読めなければ null
  const load = (url) => {
    const entry = loaded.get(url);
    if (entry && Date.now() - entry.at <= MAX_AGE_MS) {
      return entry;
    }
    // 先読みは人が見たのではないので、アクセスログに記録しない印を付ける（AccessLogInterceptor）
    const result = fetch(url, { credentials: 'same-origin', headers: { 'X-AMS-Prefetch': '1' } })
      .then((res) => {
        // ログインが切れていると、ログイン画面に移って返ってくる
        if (!res.ok || res.redirected || new URL(res.url).href !== url) {
          return null;
        }
        return res.text();
      })
      .then((html) => html && new DOMParser().parseFromString(html, 'text/html').getElementById('rate-result'))
      .catch(() => null);
    const created = { at: Date.now(), result };
    loaded.set(url, created);
    return created;
  };

  const prepare = () => {
    document.querySelectorAll('#rate-result nav.pager a[href]').forEach((link) => {
      const url = new URL(link.href, location.href).href;
      load(url);
      link.addEventListener('click', (event) => {
        // 新しいタブで開く（Ctrl・Shift・中ボタンなど）ときは、ブラウザーに任せる
        if (event.defaultPrevented || event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) {
          return;
        }
        root.classList.add('busy');
        const entry = loaded.get(url);
        if (!entry || Date.now() - entry.at > MAX_AGE_MS) {
          return;
        }
        event.preventDefault();
        entry.result.then((result) => {
          const current = document.getElementById('rate-result');
          if (!result || !current) {
            location.href = url;
            return;
          }
          current.replaceWith(document.importNode(result, true));
          // 前の CSV のメッセージ（data-csv-message）は、ふつうに移ったときと同じく消す（フラッシュは 1 回だけ出すもののため）
          document.querySelectorAll('[data-csv-message]').forEach((message) => message.remove());
          history.pushState({ prefetched: true }, '', url);
          window.scrollTo(0, 0);
          root.classList.remove('busy');
          prepare();
        });
      });
    });
  };

  prepare();
  // 入れ替えたあとに「戻る」「進む」を押したとき（アドレスだけが変わる）は、そのアドレスを読み直す
  window.addEventListener('popstate', () => {
    root.classList.add('busy');
    location.reload();
  });
})();
