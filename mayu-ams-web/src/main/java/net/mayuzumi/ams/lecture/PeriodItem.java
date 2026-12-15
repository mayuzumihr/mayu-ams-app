package net.mayuzumi.ams.lecture;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * 画面に表示する実施日・時限（講義の詳細の「実施日・時限」、出席の一覧の見出し、時限ごとの画面の「← 前の時限」「次の時限 →」）。
 *
 * @param lectureDate 実施日
 * @param periodNo    時限（1〜テナントの時限の最大番号）
 * @param recorded    出席を入力済みの人数（未入力以外の出席の行の数）
 * @param total       講義の履修者の数（出席の行がない学生も含む。出席の行の数ではない）
 */
public record PeriodItem(LocalDate lectureDate, int periodNo, int recorded, int total) {

    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("M/d（E）", Locale.JAPANESE);

    /**
     * 出席の一覧の見出しに出す日付を返す。
     *
     * @return 例：「10/5（月）」
     */
    public String shortDate() {
        return lectureDate.format(SHORT_DATE);
    }
}
