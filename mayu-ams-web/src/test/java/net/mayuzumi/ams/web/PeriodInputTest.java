package net.mayuzumi.ams.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

/** 条件の欄の期間（{@link PeriodInput}。出席率リストと出席の一括ダウンロードで共通） */
class PeriodInputTest {

    @Test
    void readsValidPeriods() {
        PeriodInput both = PeriodInput.of(" 2026-10-01 ", "2026-10-31");
        assertThat(both.from()).isEqualTo(LocalDate.of(2026, 10, 1));
        assertThat(both.to()).isEqualTo(LocalDate.of(2026, 10, 31));
        assertThat(both.error()).isEmpty();
        // 片方だけ・どちらも空でもよい。同じ日もよい
        assertThat(PeriodInput.of("2026-10-01", null).error()).isEmpty();
        assertThat(PeriodInput.of("", " ").error()).isEmpty();
        assertThat(PeriodInput.of("2026-10-01", "2026-10-01").error()).isEmpty();
    }

    @Test
    void refusesInvalidDatesAndReversedPeriods() {
        // 形が違う・ない日付・全角の数字・1000 年より前・5 桁の年
        for (String bad : new String[] {"2026/10/01", "2026-02-30", "２０２６-10-01", "0999-12-31", "+10000-01-01", "2026-1-1"}) {
            assertThat(PeriodInput.of(bad, null).error()).as(bad).hasValue(PeriodInput.INVALID);
            assertThat(PeriodInput.of(null, bad).error()).as(bad).hasValue(PeriodInput.INVALID);
            assertThat(PeriodInput.normalized(bad)).as(bad).isNull();
        }
        assertThat(PeriodInput.of("1000-01-01", "9999-12-31").error()).isEmpty();
        assertThat(PeriodInput.of("2026-10-31", "2026-10-01").error()).hasValue(PeriodInput.REVERSED);
        // 形の誤りを先に出す
        assertThat(PeriodInput.of("2026-10-31", "x").error()).hasValue(PeriodInput.INVALID);
    }

    @Test
    void normalizesRememberedDates() {
        assertThat(PeriodInput.normalized(" 2026-10-01 ")).isEqualTo("2026-10-01");
        assertThat(PeriodInput.normalized(null)).isNull();
        assertThat(PeriodInput.normalized("")).isNull();
    }
}
