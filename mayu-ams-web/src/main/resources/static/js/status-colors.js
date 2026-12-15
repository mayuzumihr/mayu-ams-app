// 出席区分の表示色（t_attendance_statuses.display_color）を画面に付ける。2 つの使い道がある：
// ・出席区分の設定（settings/attendance-statuses.html の [data-status-color]）：
//   「色なし」にチェックがあれば色の欄を止め（止めた欄は送られない）、見本の札（.status-chip）に今の色を付ける
// ・出席の 2 つの画面（lectures/attendance.html・attendances.html の [data-status-palette]）：区分ごとの CSS の規則を作る
// 色は style 属性ではなくスクリプトで付ける（CSP で style 属性・<style> は使えないが、スクリプトから付ける色と CSSStyleSheet は使える）

// 背景の色（#RRGGBB）の明るさから、読みやすい文字の色（黒か白）を決める
function statusTextColor(hex) {
  const [r, g, b] = [1, 3, 5].map((i) => {
    const c = parseInt(hex.slice(i, i + 2), 16) / 255;
    return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b > 0.179 ? '#1b1b1b' : '#ffffff';
}

// 札に色を付ける（色がなければ「色なし」の見た目）
function paintStatusChip(chip, color) {
  if (color) {
    chip.style.backgroundColor = color;
    chip.style.color = statusTextColor(color);
    chip.classList.remove('none');
  } else {
    chip.style.removeProperty('background-color');
    chip.style.removeProperty('color');
    chip.classList.add('none');
  }
}

document.querySelectorAll('[data-status-color]').forEach((cell) => {
  const input = cell.querySelector('input[type=color]');
  const noColor = cell.querySelector('input[name=noColor]');
  const chip = cell.querySelector('.status-chip');
  const update = () => {
    input.disabled = noColor.checked;
    if (chip) {
      paintStatusChip(chip, noColor.checked ? null : input.value);
    }
  };
  input.addEventListener('input', update);
  noColor.addEventListener('change', update);
  update();
});

// 出席の 2 つの画面：区分ごとの色の規則を 1 回だけ作り、ページに足す（色のない区分は規則を作らず、白のまま）。
// ・出席の一覧のマス（button.cell-status の data-v）と、区分を選ぶメニュー（#status-menu）
// ・プルダウン（時限ごとの画面の select.status・出席の一覧の見出しの「一括」select.set-column・学生の出席の一覧の「一括」select.set-date）の選択肢 1 つずつ
// ・選んでいる区分のプルダウン（:has(option:checked)。値を変えると、スクリプトなしで色も変わる）
// ・見るだけの講義の区分名の札（span.status-label の data-status）
// ・「全員を〇〇にする」（button.set-all。マウスを重ねた・押した・選んだときは、今までの薄い青のまま）
// プルダウン 1 つずつには色を書かないので、出席の一覧でプルダウンが数千あっても、規則は区分の数だけ
(() => {
  const palette = document.querySelector('[data-status-palette]');
  if (!palette) {
    return;
  }
  const rules = [];
  palette.querySelectorAll('[data-code][data-color]').forEach((item) => {
    const color = item.dataset.color;
    if (!/^#[0-9A-Fa-f]{6}$/.test(color)) {
      return;
    }
    const code = CSS.escape(item.dataset.code);
    const text = statusTextColor(color);
    rules.push(`select:is(.status, .set-column, .set-date) option[value="${code}"] { background-color: ${color}; color: ${text}; }`);
    rules.push(`select.status:has(option[value="${code}"]:checked) { background-color: ${color}; color: ${text}; }`);
    // 出席の一覧のマス（data-v は今選んでいる区分）と、区分を選ぶメニュー（attendance-grid.js）
    rules.push(`table.grid button.cell-status[data-v="${code}"] { background-color: ${color}; color: ${text}; }`);
    rules.push(`.status-menu button[data-status="${code}"] { background-color: ${color}; color: ${text}; }`);
    // 見るだけの講義の出席（時限ごとの画面・出席の一覧の、区分名の札 span.status-label）
    rules.push(`.status-label[data-status="${code}"] { background-color: ${color}; color: ${text}; }`);
    rules.push(`button.set-all[data-status="${code}"]:not(:hover, :active, :focus) {`
      + ` --pico-background-color: ${color}; --pico-border-color: rgba(0, 0, 0, .25); --pico-color: ${text}; }`);
  });
  const sheet = new CSSStyleSheet();
  sheet.replaceSync(rules.join('\n'));
  document.adoptedStyleSheets = [...document.adoptedStyleSheets, sheet];
})();
