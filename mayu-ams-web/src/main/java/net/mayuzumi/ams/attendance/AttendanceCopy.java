package net.mayuzumi.ams.attendance;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import net.mayuzumi.ams.attendance.AttendanceRepository.CopyResult;
import net.mayuzumi.ams.attendance.AttendanceRepository.GridCell;
import net.mayuzumi.ams.tenant.TenantContext;

/**
 * 時限ごとの出席の画面の「コピーして保存」（画面の出席を保存し、その時限の出席を同じ日のほかの時限にもコピーする）の処理。
 *
 * <p>時限ごとの画面（{@link PeriodController}）で使う。出席の一覧の画面の時限のコピーは、画面の選択を変えるだけで、ここは通らない。
 * 結果は、フラッシュの {@code message}（保存・コピーできたこと）と {@code copyError}（コピーしなかった理由）に入れる。
 * コピーできないとき（コピー先がないなど）も、画面の出席は保存する（変えた出席が、画面を開き直して消えないように）。
 * 実行してよいかの確認は、画面のダイアログ（{@code static/js/attendance.js}）で行う。
 */
final class AttendanceCopy {

    /** コピーしなかった理由を入れるフラッシュの名前。 */
    static final String COPY_ERROR = "copyError";

    /** コピー先の決め方（{@code scope}）：同じ日のほかのすべての時限。 */
    static final String SCOPE_ALL = "all";

    /** コピー先の決め方（{@code scope}）：同じ日の、コピー元より後の時限。 */
    static final String SCOPE_AFTER = "after";

    private AttendanceCopy() {
    }

    /**
     * 画面の出席を保存し、コピー先の決め方（{@code scope}）でコピー先を決めて、出席をコピーし、結果をフラッシュに入れる。
     *
     * <p>{@code scope} が空なら、選んだ時限（{@code selected}）にコピーする。{@value #SCOPE_ALL} は同じ日のほかのすべての時限、
     * {@value #SCOPE_AFTER} は同じ日のコピー元より後の時限で、どちらも {@code selected} は使わず、
     * DB にある同じ日の時限（{@code sameDayNos}）から決める。そのほかの値や、コピー先がないときは、
     * 画面の出席だけを保存してコピーはしない。
     *
     * @param attendances 出席の保存
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード（{@link net.mayuzumi.ams.lecture.LectureGuard} で確かめたもの）
     * @param cells       先に保存する画面の出席（空でもよい）
     * @param lectureDate 実施日（コピー元とコピー先で同じ）
     * @param sourceNo    コピー元の時限（講義にあることを確かめたもの）
     * @param scope       コピー先の決め方（空・{@value #SCOPE_ALL}・{@value #SCOPE_AFTER}）
     * @param selected    選んだコピー先の時限（{@code null} は選んでいない）
     * @param sameDayNos  講義の、この実施日の時限（コピー元を含む）
     * @param redirect    フラッシュを入れる先
     */
    static void run(AttendanceRepository attendances, TenantContext tenant, String lectureCode, List<GridCell> cells,
            LocalDate lectureDate, int sourceNo, String scope, Collection<Integer> selected,
            List<Integer> sameDayNos, RedirectAttributes redirect) {
        String source = lectureDate + " " + sourceNo + " 限";
        String reason = null;
        List<Integer> targets = List.of();
        if (scope == null || scope.isEmpty()) {
            targets = selected == null ? List.of() : selected.stream().filter(no -> no != sourceNo).toList();
            if (targets.isEmpty()) {
                reason = "コピー先の時限を選んでください。";
            }
        } else if (scope.equals(SCOPE_ALL)) {
            targets = sameDayNos.stream().filter(no -> no != sourceNo).toList();
            if (targets.isEmpty()) {
                reason = "この日には " + source + " のほかに時限がないため、";
            }
        } else if (scope.equals(SCOPE_AFTER)) {
            targets = sameDayNos.stream().filter(no -> no > sourceNo).toList();
            if (targets.isEmpty()) {
                reason = "この日には " + source + " より後の時限がないため、";
            }
        } else {
            reason = "コピー先の決め方が正しくありません。";
        }
        // 出席の行がない学生の未入力をコピーするには、未入力の区分の行が要る（なければコピー全体を取り消すことになる）。
        // そのときも、画面の出席は保存する（保存では未入力の行を作らない）
        Optional<String> unregistered = reason == null
                ? attendances.unrecordedMissingError(tenant, "コピーはしていません")
                : Optional.empty();
        if (unregistered.isPresent()) {
            int saved = attendances.saveGrid(tenant, lectureCode, cells);
            redirect.addFlashAttribute("message", "出席を保存しました（" + saved + " 名を変更）。");
            redirect.addFlashAttribute(COPY_ERROR, unregistered.get());
            return;
        }
        if (reason != null) {
            // コピーはしないが、画面の出席は保存する
            int saved = attendances.saveGrid(tenant, lectureCode, cells);
            redirect.addFlashAttribute("message", "出席を保存しました（" + saved + " 名を変更）。");
            redirect.addFlashAttribute(COPY_ERROR, reason + "コピーはしていません。");
            return;
        }
        CopyResult result;
        try {
            result = attendances.saveAndCopy(tenant, lectureCode, cells, lectureDate, sourceNo, targets);
        } catch (DataIntegrityViolationException | ConcurrencyFailureException e) {
            redirect.addFlashAttribute(COPY_ERROR,
                    "出席区分か履修者が変わったため、保存もコピーもできませんでした。画面を開き直して、もう一度操作してください。");
            return;
        }
        String saved = "出席を保存し（" + result.saved() + " 名を変更）、";
        if (result.copied().isEmpty()) {
            redirect.addFlashAttribute("message", "出席を保存しました（" + result.saved() + " 名を変更）。");
            redirect.addFlashAttribute(COPY_ERROR, numbers(result.missing()) + " 限 はこの日にないため、コピーはしていません。");
            return;
        }
        String missing = result.missing().isEmpty() ? ""
                : "（" + numbers(result.missing()) + " 限 はこの日にないため、コピーしていません）";
        redirect.addFlashAttribute("message", saved + source + " の出席を、" + numbers(result.copied())
                + " 限 にコピーしました（" + result.changed() + " 件を変更）。" + missing);
    }

    private static String numbers(List<Integer> periodNos) {
        return periodNos.stream().map(String::valueOf).collect(Collectors.joining("・"));
    }
}
