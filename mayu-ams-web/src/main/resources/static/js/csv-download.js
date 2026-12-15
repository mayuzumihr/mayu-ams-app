// 出席率リストの「CSV でダウンロード」で、CSV を作っているあいだダイアログ（#csv-dialog）を出す。
// - リンク（data-csv-download）を押したら、URL に印（dl。乱数）を付けて開く（画面はそのまま。CSV ができると
//   ダウンロードになり、作れないときはサーバーがリストの画面に戻すので、画面が変わる）。
// - ダイアログは、押してから DIALOG_DELAY_MS たってもダウンロードが始まらないときだけ開く（すぐにできる CSV で一瞬だけ出さないため）。
//   開く直前に進み具合をもう 1 回問い合わせ、その答えを出してから開く（定期の問い合わせと重なって、数え終えているのに
//   「件数を数えています…」が一瞬出ないため。答えが届かなくても開く）。
//   それまではカーソルを待ちの形にし（html の busy。app.css）、ダイアログを開いたら外す（ダイアログの進み具合で分かるため。
//   外さないと、キャンセルのボタンの上も待ちの形になる）。作っているあいだは、リンクをもう一度押しても受けない。
// - サーバーは CSV を送り始めるときに、同じ印の cookie（ams_download。パスは /。CsvWatch.downloadCookie）を付けるので、
//   それが届いたら（ダウンロードが始まったら）ダイアログを閉じ、cookie を消す。10 分たっても届かなければ閉じる。
// - ダウンロードが始まったら、前の CSV のメッセージ（data-csv-message。「キャンセルしました」など）を消す（もう当てはまらないため）。
//   ダウンロードが始まらずに閉じたとき（10 分たった・CSV が見つからない）は消さない。
// - 3 秒ごとに進み具合（data-progress-url）を問い合わせ、件数を数えている・何行まで書いたか・経過の秒数を出す。
//   この問い合わせが、画面が開いている知らせになる（途切れて 15 秒たつと、サーバーが CSV をやめる。CsvWatch）。
// - 「キャンセル」はフォーム（data-csv-cancel）を送る。サーバーは次の区切りのあいだでやめ、リストの画面に戻す（画面が変わる）。
//   Esc ではダイアログを閉じない（閉じても CSV は止まらないため）。
// - 結果は先読み（page-prefetch.js）で入れ替わるので、リンクではなく document で押したことを受ける。
// - 「前の CSV の処理…が終わるまで…」（data-csv-busy）は、3 秒ごとにその URL に問い合わせ、前の CSV が終わったら消す（10 分まで）。
(() => {
  const COOKIE = 'ams_download';
  const MAX_WAIT_MS = 10 * 60 * 1000;
  // 問い合わせの間隔（キープアライブ）。サーバーの CsvWatch.POLL_MS と同じ値にする（途切れてその 5 倍たつと、サーバーが CSV をやめる）
  const POLL_MS = 3000;
  // 押してから、ダイアログを開くまでの時間（問い合わせの間隔とは別の値。たまたま同じ 3 秒）
  const DIALOG_DELAY_MS = 3000;
  const root = document.documentElement;
  const dialog = document.getElementById('csv-dialog');
  let stopWaiting = null;

  const readJson = async (url) => {
    try {
      const response = await fetch(url, { cache: 'no-store', credentials: 'same-origin', headers: { Accept: 'application/json' } });
      if (!response.ok || !(response.headers.get('Content-Type') || '').includes('json')) {
        return null;
      }
      return await response.json();
    } catch (e) {
      return null;
    }
  };

  const open = (link) => {
    const bytes = new Uint8Array(16);
    crypto.getRandomValues(bytes);
    const token = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
    const url = new URL(link.href, location.href);
    url.searchParams.set('dl', token);

    const status = dialog.querySelector('[data-csv-status]');
    const bar = dialog.querySelector('[data-csv-bar]');
    const elapsed = dialog.querySelector('[data-csv-elapsed]');
    const cancel = dialog.querySelector('form[data-csv-cancel]');
    const button = cancel.querySelector('button');
    cancel.elements.dl.value = token;
    status.textContent = '件数を数えています…';
    bar.removeAttribute('value');
    elapsed.textContent = '0';
    button.disabled = false;

    const started = Date.now();
    let seen = false;
    let gone = 0;
    let canceling = false;
    // この CSV を待っているあいだ true（閉じたら false。開く直前の問い合わせの答えが、閉じたあとに届いたときに開かないため）
    let active = true;
    let opening = false;
    const progressUrl = new URL(dialog.dataset.progressUrl, location.href);
    progressUrl.searchParams.set('dl', token);

    // 問い合わせは同時に 1 つだけ送る（答えを待っているあいだに呼ばれたら、その答えを待つ。開く直前の問い合わせと定期の問い合わせが重ならないため）
    let pending = null;
    const poll = () => {
      if (pending === null) {
        pending = ask().finally(() => { pending = null; });
      }
      return pending;
    };
    const ask = async () => {
      const state = await readJson(progressUrl.href);
      if (!state || !active) {
        return;
      }
      if (state.state === 'none') {
        // 作り終えた・やめたあとは、画面が変わるか cookie が届く。どちらも来なければ（3 回続けて）閉じる
        gone = seen ? gone + 1 : 0;
        if (gone >= 3) {
          stopWaiting();
        }
        return;
      }
      seen = true;
      gone = 0;
      if (canceling) {
        return;
      }
      if (state.state === 'counting') {
        status.textContent = '件数を数えています…';
        bar.removeAttribute('value');
      } else {
        const total = Math.max(0, state.total);
        const rows = Math.min(state.rows, total);
        const percent = total > 0 ? Math.floor((rows * 100) / total) : 100;
        status.textContent = `${rows.toLocaleString('ja-JP')} / ${total.toLocaleString('ja-JP')} 行（${percent}%）`;
        bar.max = Math.max(1, total);
        bar.value = total > 0 ? rows : 1;
      }
    };

    const tick = setInterval(() => {
      const waited = Date.now() - started;
      elapsed.textContent = String(Math.floor(waited / 1000));
      const arrived = document.cookie.split(';').some((pair) => pair.trim() === COOKIE + '=' + token);
      if (arrived) {
        document.querySelectorAll('[data-csv-message]').forEach((message) => message.remove());
        stopWaiting();
      } else if (waited > MAX_WAIT_MS) {
        stopWaiting();
      } else if (waited >= DIALOG_DELAY_MS && !opening) {
        opening = true;
        poll().finally(() => {
          if (active && !dialog.open) {
            root.classList.remove('busy');
            dialog.showModal();
          }
        });
      }
    }, 300);
    const polling = setInterval(poll, POLL_MS);

    const onCancel = async (event) => {
      event.preventDefault();
      if (canceling) {
        return;
      }
      canceling = true;
      button.disabled = true;
      status.textContent = 'キャンセルしています…';
      try {
        await fetch(cancel.action, { method: 'POST', body: new FormData(cancel), credentials: 'same-origin' });
      } catch (e) {
        // 届かなかったときは、画面が閉じられたときと同じく、問い合わせが途切れてからサーバーがやめる
      }
    };
    cancel.addEventListener('submit', onCancel);

    stopWaiting = () => {
      active = false;
      clearInterval(tick);
      clearInterval(polling);
      cancel.removeEventListener('submit', onCancel);
      document.cookie = COOKIE + '=; Max-Age=0; Path=/; SameSite=Lax';
      root.classList.remove('busy');
      if (dialog.open) {
        dialog.close();
      }
      stopWaiting = null;
    };

    root.classList.add('busy');
    location.assign(url.href);
    poll();
  };

  if (dialog) {
    // Esc で閉じない（閉じても CSV は止まらない。「キャンセル」を押してもらう）
    dialog.addEventListener('cancel', (event) => event.preventDefault());

    document.addEventListener('click', (event) => {
      const link = event.target instanceof Element ? event.target.closest('a[data-csv-download]') : null;
      // 新しいタブで開く（Ctrl・Shift・中ボタンなど）ときは、ブラウザーに任せる
      if (!link || event.defaultPrevented || event.button !== 0
          || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) {
        return;
      }
      event.preventDefault();
      // 作っているあいだ（ダイアログを開く前も）は、もう一度押しても受けない
      if (stopWaiting === null) {
        open(link);
      }
    });

    // 「戻る」でブラウザーが前の画面をそのまま出したとき（ダイアログが開いたまま）は閉じる
    window.addEventListener('pageshow', () => {
      if (stopWaiting !== null) {
        stopWaiting();
      }
    });
  }

  // 「前の CSV の処理…が終わるまで…」は、前の処理が終わったら消す
  const busy = document.querySelector('[data-csv-busy]');
  if (busy) {
    const started = Date.now();
    const timer = setInterval(async () => {
      // 次の CSV のダウンロードが始まってメッセージを消したとき（上）も、問い合わせをやめる
      if (!busy.isConnected || Date.now() - started > MAX_WAIT_MS) {
        clearInterval(timer);
        return;
      }
      const state = await readJson(busy.dataset.csvBusy);
      if (state && state.busy === false) {
        clearInterval(timer);
        busy.remove();
      }
    }, POLL_MS);
  }
})();
