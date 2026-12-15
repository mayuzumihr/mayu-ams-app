package net.mayuzumi.ams.attendance;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.springframework.web.util.UriComponentsBuilder;

import net.mayuzumi.ams.web.PeriodInput;

/**
 * 出席の一覧（講義ごと・学生ごと）の条件の期間（開始日・終了日。2026-12-08。利用者の指示）。
 *
 * <p>実施日・時限の列を、この期間の中の実施日だけにする。日付の決まりは出席率リスト・ファイル操作と同じ（{@link PeriodInput}）。
 * 月の表を受け取る URL・保存のあとの戻り先にも同じ条件を付ける（{@link #appendTo}）。
 *
 * @param from  期間の最初の日（{@code null} なら制限しない）
 * @param to    期間の最後の日（{@code null} なら制限しない）
 * @param error 正しくないときの理由（画面に出す文）
 */
record GridPeriod(LocalDate from, LocalDate to, Optional<String> error) {

    /** 条件のない期間。 */
    static final GridPeriod ALL = new GridPeriod(null, null, Optional.empty());

    /**
     * 画面の入力から期間を読む。
     *
     * @param params 画面の入力（{@code from}・{@code to}）
     * @return 期間
     */
    static GridPeriod of(Map<String, String> params) {
        PeriodInput period = PeriodInput.of(params.get("from"), params.get("to"));
        return new GridPeriod(period.from(), period.to(), period.error());
    }

    /**
     * 実施日が期間の中にあるか。
     *
     * @param date 実施日
     * @return 期間の中なら {@code true}
     */
    boolean contains(LocalDate date) {
        return (from == null || !date.isBefore(from)) && (to == null || !date.isAfter(to));
    }

    /**
     * URL に付ける条件（空のものは付けない）。
     *
     * @return 欄の名前 → 値
     */
    Map<String, String> query() {
        Map<String, String> q = new LinkedHashMap<>();
        if (from != null) {
            q.put("from", from.toString());
        }
        if (to != null) {
            q.put("to", to.toString());
        }
        return q;
    }

    /**
     * パスに期間の条件を付ける。
     *
     * @param b パス（アプリの中のパス）
     * @return 条件を付けて符号化したパス
     */
    String appendTo(UriComponentsBuilder b) {
        query().forEach(b::queryParam);
        return b.encode().build().toUriString();
    }
}
