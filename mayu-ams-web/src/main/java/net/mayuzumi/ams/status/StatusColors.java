package net.mayuzumi.ams.status;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 出席区分の表示色（{@code t_attendance_statuses.display_color}）の形と、画面のパレットに出す見本の色。
 *
 * <p>色は {@code #RRGGBB} の形で、大文字にそろえて保存する（ブラウザーの色の欄は小文字で送ってくる）。
 * 形は DB の確認制約 {@code chk_attendance_statuses_color} でも確かめる。
 */
final class StatusColors {

    /**
     * パレットに出す見本の色（緑・赤・黄・橙・青・紫・水色・桃・黄緑・灰）。
     *
     * <p>出席の表で文字が読めるよう、どれも薄い色にした（2026-11-24 に利用者と決めた）。見本のほかの色も選べる。
     */
    static final List<String> PALETTE = List.of("#D9F2DC", "#FBD9D9", "#FFF1BF", "#FFE0C2", "#D6E6FB",
            "#E7DDF7", "#D4F1F4", "#F9DDEB", "#E8F5C8", "#E6E6E6");

    private static final Pattern COLOR = Pattern.compile("#[0-9A-Fa-f]{6}");

    private StatusColors() {
    }

    /**
     * 画面から来た色（空でないもの）を、保存する形に直す。
     *
     * @param color 色の欄の値
     * @return 保存する色（{@code #RRGGBB} の大文字）。形が正しくなければ空
     */
    static Optional<String> normalize(String color) {
        String c = color.strip();
        return COLOR.matcher(c).matches() ? Optional.of(c.toUpperCase(Locale.ROOT)) : Optional.empty();
    }
}
