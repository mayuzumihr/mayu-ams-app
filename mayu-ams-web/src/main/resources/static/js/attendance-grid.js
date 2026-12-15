// 出席の一覧の画面（lectures/attendances.html と students/attendances.html の form[data-grid-form]）。2026-11-26 に、軽い形に作り直した：
// ・2026-12-08 から、学生の出席の一覧（講義が縦）でも使う。行の data-s は、講義の一覧では学籍番号、学生の一覧では講義コード。
//   学生の一覧では、その講義に時限がないマスは空欄（ボタンのない td.cell）、見出しの「一括」は日付ごと（select.set-date）
// ・マスは区分の名前を出すボタン（button.cell-status。data-o は保存してある区分、data-v は今選んでいる区分）。
//   押すと区分を選ぶメニュー（#status-menu）を 1 つだけマスの近くに出す（マスごとのプルダウンは、数万あると画面を作るのが遅いため）
// ・表は 1 か月ごと。最初の月の表は画面にあり、ほかの月の枠（.grid-scroll[data-src]）は、スクロールで近づいたときに表を受け取って入れる
// ・見出しの「一括」（その列の全員）と「<->」「-->」（同じ日のほかの時限に写す）は、画面の選択を変えるだけ
// ・変えたマスに色（td.changed）と、保存のボタンの右に変えた件数。保存のときは、変えたマスだけを欄（a_実施日_時限_学籍番号）にして送る
// ・保存しないで画面を離れるときに確かめる
(() => {
  const form = document.querySelector('form[data-grid-form]');
  const menu = document.getElementById('status-menu');
  if (!form || !menu) {
    return;
  }
  const items = Array.from(menu.querySelectorAll('button[data-status]'));
  const names = new Map(items.map((item) => [item.dataset.status, item.textContent]));
  const counters = form.querySelectorAll('.changed-count');
  const changesBox = form.querySelector('[data-grid-changes]');
  // 今の区分が保存してある区分と違うマス
  const changed = new Set();
  // 列（実施日_時限）→ その列のマス（行の並びの順。講義の一覧の時限のコピーが行の番号で対応させる）。月の表を入れるたびに足す
  const columns = new Map();
  // 実施日 → その日のマス（学生の出席の一覧の、日付ごとの「一括」）
  const dates = new Map();
  // マス → 列と学籍番号（送る欄の名前を作る）
  const cellOf = new WeakMap();
  let submitting = false;

  // 変えた件数を出す
  const showCount = () => {
    const text = changed.size > 0 ? `${changed.size} 件を変更（まだ保存していません）` : '';
    counters.forEach((counter) => {
      if (counter.textContent !== text) {
        counter.textContent = text;
      }
    });
  };

  // マスの区分を変える（区分の名前・色・変えたマスの印）
  const setStatus = (button, code) => {
    if (button.dataset.v === code) {
      return;
    }
    button.dataset.v = code;
    button.textContent = names.get(code) ?? code;
    const isChanged = code !== button.dataset.o;
    button.parentElement.classList.toggle('changed', isChanged);
    if (isChanged) {
      changed.add(button);
    } else {
      changed.delete(button);
    }
  };

  // 入れた月の表のマスを、列ごと・日付ごとにまとめる。見出しの data-col（実施日_時限）は、行のマス（td.cell）の並びと同じ順。
  // マスのボタンがない所（学生の一覧の空欄・参照のみの札）は飛ばす（並びの番号は td で数えるので、ずれない）
  const register = (table) => {
    const cols = Array.from(table.querySelectorAll('thead tr.head-period th[data-col]'), (th) => th.dataset.col);
    table.querySelectorAll('tbody tr[data-s]').forEach((tr) => {
      tr.querySelectorAll('td.cell').forEach((td, i) => {
        const button = td.querySelector('button.cell-status');
        const col = cols[i];
        if (!button || !col) {
          return;
        }
        cellOf.set(button, { col, student: tr.dataset.s });
        if (!columns.has(col)) {
          columns.set(col, []);
        }
        columns.get(col).push(button);
        const date = col.split('_')[0];
        if (!dates.has(date)) {
          dates.set(date, []);
        }
        dates.get(date).push(button);
      });
    });
  };

  // ==== 区分を選ぶメニュー ====
  let openFor = null;
  const closeMenu = (focusCell) => {
    if (!openFor) {
      return;
    }
    const cell = openFor;
    openFor = null;
    menu.hidden = true;
    if (focusCell) {
      cell.focus({ preventScroll: true });
    }
  };
  const openMenu = (cell) => {
    openFor = cell;
    items.forEach((item) => item.setAttribute('aria-checked', String(item.dataset.status === cell.dataset.v)));
    menu.hidden = false;
    // マスの下に出す。下に入らなければ上に出す（ページの中の位置。スクロールしたら閉じる）
    const rect = cell.getBoundingClientRect();
    const height = menu.offsetHeight;
    const width = menu.offsetWidth;
    let top = rect.bottom + 2;
    if (top + height > window.innerHeight && rect.top - height - 2 >= 0) {
      top = rect.top - height - 2;
    }
    const left = Math.max(4, Math.min(rect.left, window.innerWidth - width - 4));
    menu.style.top = `${top + window.scrollY}px`;
    menu.style.left = `${left + window.scrollX}px`;
    (items.find((item) => item.dataset.status === cell.dataset.v) ?? items[0]).focus({ preventScroll: true });
  };
  menu.addEventListener('click', (event) => {
    const item = event.target.closest('button[data-status]');
    if (!item || !openFor) {
      return;
    }
    setStatus(openFor, item.dataset.status);
    showCount();
    closeMenu(true);
  });
  // メニューの中のキー：↑↓ で区分を移る、Home・End、Esc で閉じる、Tab でも閉じる（選んだ区分は Enter・スペースで決める）
  menu.addEventListener('keydown', (event) => {
    const i = items.indexOf(document.activeElement);
    const moves = { ArrowDown: i + 1, ArrowUp: i - 1, Home: 0, End: items.length - 1 };
    if (event.key in moves) {
      event.preventDefault();
      items[(moves[event.key] + items.length) % items.length].focus();
    } else if (event.key === 'Escape' || event.key === 'Tab') {
      event.preventDefault();
      closeMenu(true);
    }
  });
  // メニューの外を押した・スクロールした・画面の大きさが変わったら閉じる
  document.addEventListener('pointerdown', (event) => {
    if (openFor && !menu.contains(event.target) && event.target !== openFor) {
      closeMenu(false);
    }
  });
  document.addEventListener('scroll', () => closeMenu(false), { capture: true, passive: true });
  window.addEventListener('resize', () => closeMenu(false));

  // ==== マス・一括・写す（フォームの中で受ける。あとから入れた月の表にも効く） ====
  form.addEventListener('click', (event) => {
    const cell = event.target.closest('button.cell-status');
    if (cell) {
      if (openFor === cell) {
        closeMenu(true);
      } else {
        openMenu(cell);
      }
      return;
    }
    // 「<->」（同じ日のほかのすべての時限へ）「-->」（同じ日のこれ以降の時限へ）：その列の画面の区分（変えたものも含む）を、同じ日のほかの列に写す。
    // どのボタンも押せる。その日の最初の時限の「<->」は「-->」と同じ結果になり、最後の時限の「-->」（時限が 1 つの日はどちらも）は写す先がないので何も変えない
    const copy = event.target.closest('button.quick-copy-button');
    if (copy) {
      const { date, scope } = copy.dataset;
      const no = Number(copy.dataset.no);
      const source = columns.get(`${date}_${no}`) ?? [];
      columns.forEach((cells, key) => {
        const [targetDate, targetNo] = key.split('_');
        if (targetDate !== date || Number(targetNo) === no || (scope === 'after' && Number(targetNo) < no)) {
          return;
        }
        cells.forEach((cell, row) => { setStatus(cell, source[row].dataset.v); });
      });
      showCount();
    }
  });
  // 見出しの「一括」：講義の一覧はその列の全員（select.set-column）、学生の一覧はその日の全部の講義（select.set-date）を同じ区分にする
  form.addEventListener('change', (event) => {
    const setter = event.target;
    if (!setter.matches('select.set-column, select.set-date') || setter.value === '') {
      return;
    }
    const cells = setter.matches('select.set-date') ? dates.get(setter.dataset.date) : columns.get(setter.dataset.column);
    (cells ?? []).forEach((cell) => { setStatus(cell, setter.value); });
    setter.value = '';
    showCount();
  });
  // マスに移ったときに、読み上げ用の名前（行の学籍番号か講義コード・実施日・時限・区分）を付ける（マスごとに HTML に書かないため）
  form.addEventListener('focusin', (event) => {
    const cell = event.target;
    if (!cell.matches('button.cell-status')) {
      return;
    }
    const info = cellOf.get(cell);
    if (info) {
      const [date, no] = info.col.split('_');
      cell.setAttribute('aria-label', `${info.student} ${date} ${no} 限：${cell.textContent}`);
      cell.setAttribute('aria-haspopup', 'menu');
    }
  });

  // ==== 保存 ====
  form.addEventListener('submit', () => {
    submitting = true;
    closeMenu(false);
    const inputs = [];
    changed.forEach((cell) => {
      const info = cellOf.get(cell);
      const input = document.createElement('input');
      input.type = 'hidden';
      input.name = `a_${info.col}_${info.student}`;
      input.value = cell.dataset.v;
      inputs.push(input);
    });
    changesBox.replaceChildren(...inputs);
  });
  window.addEventListener('beforeunload', (event) => {
    if (!submitting && changed.size > 0) {
      event.preventDefault();
    }
  });
  // 戻るボタンで戻ったとき（画面はそのまま残っている）
  window.addEventListener('pageshow', () => { submitting = false; });

  // ==== 月の表の読み込み ====
  const load = async (box) => {
    if (box.dataset.state === 'loading' || box.dataset.state === 'loaded') {
      return;
    }
    box.dataset.state = 'loading';
    const note = document.createElement('p');
    note.className = 'grid-loading';
    note.textContent = 'この月の表を読み込んでいます…';
    box.replaceChildren(note);
    try {
      // ログインが切れているとログイン画面へ移されるので、移らずに失敗にする
      const response = await fetch(box.dataset.src, { credentials: 'same-origin', redirect: 'manual' });
      if (!response.ok) {
        throw new Error(`HTTP ${response.status}`);
      }
      const template = document.createElement('template');
      template.innerHTML = await response.text();
      const table = template.content.querySelector('table[data-month-table]');
      if (!table) {
        throw new Error('no table');
      }
      box.replaceChildren(table);
      box.style.removeProperty('min-height');
      box.dataset.state = 'loaded';
      register(table);
    } catch (e) {
      box.dataset.state = 'error';
      note.textContent = 'この月の表を読み込めませんでした（ログインが切れたときは、画面を開き直してください）。';
      const retry = document.createElement('button');
      retry.type = 'button';
      retry.className = 'secondary outline';
      retry.textContent = 'もう一度読み込む';
      retry.addEventListener('click', () => load(box));
      note.append(' ', retry);
    }
  };
  // 読み込む前の枠は、表とほぼ同じ高さにしておく（見出し 4 段＋履修者の行。枠のいちばん高い 75vh まで）。読み込んだときに下の段がずれないように
  const observer = new IntersectionObserver((entries) => {
    entries.forEach((entry) => {
      if (entry.isIntersecting) {
        observer.unobserve(entry.target);
        load(entry.target);
      }
    });
  }, { rootMargin: '400px 0px' });
  form.querySelectorAll('.grid-scroll[data-src]').forEach((box) => {
    if (box.dataset.state === 'loaded') {
      const table = box.querySelector('table[data-month-table]');
      if (table) {
        register(table);
      }
      return;
    }
    box.style.minHeight = `${Math.min(window.innerHeight * 0.75, 90 + Number(box.dataset.rows) * 23)}px`;
    observer.observe(box);
  });
})();
