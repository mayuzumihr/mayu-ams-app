package net.mayuzumi.ams.lecture;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;
import java.util.function.Supplier;

/**
 * 講義の詳細の「実施日・時限」の一覧を、1 か月ごとに区切って出すための値。
 *
 * <p>出す月は URL の {@code pm}（{@code 2026-10} の形）で選び、「← 前の月」「次の月 →」で、時限のある前後の月に切り替える
 * （時限のない月は飛ばす）。月を選んでいないとき、選んだ月に時限がないときは、今日の月、なければ今日より前でいちばん近い月、
 * それもなければいちばん早い月を出す。
 *
 * @param current  出している月（講義に時限が 1 つもなければ {@code null}）
 * @param previous 時限のある、1 つ前の月（なければ {@code null}）
 * @param next     時限のある、1 つ後の月（なければ {@code null}）
 * @param periods  出している月の時限（実施日・時限の順）
 * @param total    講義のすべての月の時限の数
 */
public record PeriodMonths(YearMonth current, YearMonth previous, YearMonth next, List<PeriodItem> periods, int total) {

    /**
     * 講義の時限から、出す月を決める。
     *
     * @param all    講義のすべての時限（実施日・時限の順）
     * @param wanted 選んだ月（選んでいなければ {@code null}）
     * @param today  今日の日付を返すもの（月を決めるのに要るときだけ呼ぶ）
     * @return 出す月と、その月の時限
     */
    static PeriodMonths of(List<PeriodItem> all, YearMonth wanted, Supplier<LocalDate> today) {
        TreeSet<YearMonth> months = new TreeSet<>();
        all.forEach(p -> months.add(YearMonth.from(p.lectureDate())));
        if (months.isEmpty()) {
            return new PeriodMonths(null, null, null, List.of(), 0);
        }
        YearMonth current = wanted;
        if (current == null || !months.contains(current)) {
            current = months.floor(YearMonth.from(today.get()));
            if (current == null) {
                current = months.first();
            }
        }
        YearMonth shown = current;
        return new PeriodMonths(shown, months.lower(shown), months.higher(shown),
                all.stream().filter(p -> YearMonth.from(p.lectureDate()).equals(shown)).toList(), all.size());
    }

    /**
     * URL の月（{@code 2026-10} の形）を読む。
     *
     * @param value URL の値（なければ {@code null}）
     * @return 月。値がないとき、形が合わないときは {@code null}
     */
    public static YearMonth parse(String value) {
        if (value == null) {
            return null;
        }
        try {
            return YearMonth.parse(value.strip());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /**
     * 画面に出す月の名前を作る。
     *
     * @param month 月
     * @return 例：「2026 年 10 月」
     */
    public static String label(YearMonth month) {
        return month.getYear() + " 年 " + month.getMonthValue() + " 月";
    }

    /**
     * 月へ移るリンクと月の出席率の見出しに出す、月の短い名前を作る。
     *
     * <p>出席の一覧（講義ごと・学生ごと）の月が 2 つ以上の年にまたがるときだけ、年を付ける（同じ「10 月」が 2 つ出ないように）。
     *
     * @param month     月
     * @param manyYears 一覧の月が 2 つ以上の年にまたがるか（{@link #spansYears}）
     * @return 例：「10 月」、年にまたがるときは「2026/10 月」
     */
    public static String shortLabel(YearMonth month, boolean manyYears) {
        return (manyYears ? month.getYear() + "/" : "") + month.getMonthValue() + " 月";
    }

    /**
     * 月が 2 つ以上の年にまたがるかを返す。
     *
     * @param months 月
     * @return 年が 2 つ以上なら {@code true}
     */
    public static boolean spansYears(Collection<YearMonth> months) {
        return months.stream().map(YearMonth::getYear).distinct().count() > 1;
    }

    /**
     * 出している月の名前を返す。
     *
     * @return 例：「2026 年 10 月」
     */
    public String currentLabel() {
        return label(current);
    }
}
