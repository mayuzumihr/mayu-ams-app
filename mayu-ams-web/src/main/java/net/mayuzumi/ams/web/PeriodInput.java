package net.mayuzumi.ams.web;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 条件の欄の期間（開始日・終了日。出席率リストと出席の一括ダウンロードで共通）。
 *
 * <p>日付は 2026-10-01 の形（4 桁の年）で、DB の DATE で扱える年（1000〜9999 年）だけ。全角の数字・{@code +10000-01-01}・{@code 0000-01-01} などは
 * 正しくない日付とする。片方だけ・どちらも空でもよい。決まりはここだけに書く（2026-12-04 に、2 つのコントローラーから移した）。
 *
 * @param from  開始日（空・正しくなければ {@code null}）
 * @param to    終了日（空・正しくなければ {@code null}）
 * @param error 正しくないときの理由（画面に出す文）
 */
public record PeriodInput(LocalDate from, LocalDate to, Optional<String> error) {

    /** 日付の形が正しくないときの文。 */
    public static final String INVALID = "期間の日付は yyyy-MM-dd の形で入力してください。";

    /** 開始日が終了日より後のときの文。 */
    public static final String REVERSED = "期間の開始日は、終了日と同じか前の日にしてください。";

    private static final Pattern DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");
    private static final int MIN_YEAR = 1000;

    /**
     * 画面の入力から期間を読む。
     *
     * <p>どちらかの日付が正しくなければ {@link #INVALID}、開始日が終了日より後なら {@link #REVERSED}。
     *
     * @param from 開始日の欄（{@code null}・空でもよい）
     * @param to   終了日の欄（{@code null}・空でもよい）
     * @return 期間と理由
     */
    public static PeriodInput of(String from, String to) {
        Optional<LocalDate> start = parse(from);
        Optional<LocalDate> end = parse(to);
        if ((isPresent(from) && start.isEmpty()) || (isPresent(to) && end.isEmpty())) {
            return new PeriodInput(start.orElse(null), end.orElse(null), Optional.of(INVALID));
        }
        if (start.isPresent() && end.isPresent() && start.get().isAfter(end.get())) {
            return new PeriodInput(start.get(), end.get(), Optional.of(REVERSED));
        }
        return new PeriodInput(start.orElse(null), end.orElse(null), Optional.empty());
    }

    /**
     * 覚える・欄に入れる日付の形にする（条件の記憶。{@link RememberedConditions}）。
     *
     * @param value 日付の文字
     * @return 正しい日付なら 2026-10-01 の形。空・正しくなければ {@code null}
     */
    public static String normalized(String value) {
        return parse(value).map(LocalDate::toString).orElse(null);
    }

    // 正しい日付なら、その日付（空・正しくなければ空）
    private static Optional<LocalDate> parse(String value) {
        if (!isPresent(value)) {
            return Optional.empty();
        }
        String text = value.strip();
        if (!DATE.matcher(text).matches()) {
            return Optional.empty();
        }
        try {
            LocalDate date = LocalDate.parse(text);
            return date.getYear() < MIN_YEAR ? Optional.empty() : Optional.of(date);
        } catch (DateTimeException e) {
            return Optional.empty();
        }
    }

    private static boolean isPresent(String value) {
        return value != null && !value.isBlank();
    }
}
