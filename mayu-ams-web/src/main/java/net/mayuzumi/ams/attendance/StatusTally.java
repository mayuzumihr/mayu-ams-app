package net.mayuzumi.ams.attendance;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import net.mayuzumi.ams.attendance.AttendanceRepository.StatusItem;
import net.mayuzumi.ams.lecture.StudentItem;

/**
 * 時限ごとの出席区分から、出席の集計（出席として数える時限の数・出席すべき時限の数）を作る（2026-12-09）。
 *
 * <p>講義の出席の一覧と学生の出席の一覧の「出席率（月）」で同じ数え方にするためのもの。
 * 区分は表のフラグ（{@code counts_as_attended}・{@code counts_as_required}）で決め、名前では決めない。
 * 出席の行がない時限は、呼ぶ側が未入力の区分のコードを渡す。表にない区分は、どちらにも数えない。
 *
 * @param byCode 出席区分コード（大文字）→ 出席区分
 */
record StatusTally(Map<String, StatusItem> byCode) {

    /**
     * 出席区分の一覧から作る。
     *
     * @param statuses 出席区分
     * @return 集計を作るもの
     */
    static StatusTally of(List<StatusItem> statuses) {
        Map<String, StatusItem> byCode = new HashMap<>();
        for (StatusItem st : statuses) {
            byCode.put(st.statusCode().toUpperCase(Locale.ROOT), st);
        }
        return new StatusTally(byCode);
    }

    /**
     * 時限の出席区分を数える。
     *
     * @param code        行のコード（学籍番号か講義コード）
     * @param name        行の名前（学生の氏名か講義名）
     * @param statusCodes 数える時限の出席区分コード（1 時限に 1 つ）
     * @return 出席の集計
     */
    StudentItem count(String code, String name, Collection<String> statusCodes) {
        int attended = 0;
        int required = 0;
        for (String statusCode : statusCodes) {
            StatusItem st = byCode.get(statusCode.toUpperCase(Locale.ROOT));
            if (st != null && st.countsAsAttended()) {
                attended++;
            }
            if (st != null && st.countsAsRequired()) {
                required++;
            }
        }
        return new StudentItem(code, name, attended, required);
    }
}
