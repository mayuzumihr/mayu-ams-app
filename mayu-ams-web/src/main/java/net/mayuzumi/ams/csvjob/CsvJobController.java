package net.mayuzumi.ams.csvjob;

import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import jakarta.servlet.http.HttpServletRequest;
import net.mayuzumi.ams.tenant.CurrentUser;

/**
 * CSV の処理のダイアログと赤字が問い合わせる URL（{@code /csv/…}）。出席率リストの CSV と、ファイル操作の一括の処理で共通。
 *
 * <p>どれもログインが要る。進み具合・キャンセルは、ログインのセッションの値でやりとりする（{@link CsvWatch}）。
 * 2026-12-02 に、{@code /lists/csv/…} から移した（一括の画面からも使うため）。
 */
@Controller
@RequestMapping("/csv")
class CsvJobController {

    private final CsvWatch watch;
    private final CsvUserLock lock;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param watch 処理のあいだ、画面のダイアログと進み具合・キャンセルをやりとりする部品
     * @param lock  同じ人の処理を同時に 1 つにするロック
     */
    CsvJobController(CsvWatch watch, CsvUserLock lock) {
        this.watch = watch;
        this.lock = lock;
    }

    /**
     * 処理の進み具合を返し、画面が開いていることを記録する（{@code GET /csv/progress}、ダイアログが 3 秒ごとに問い合わせる）。
     *
     * @param token   処理の印（{@code dl}）
     * @param request 今のリクエスト（ログインのセッション）
     * @return 進み具合（{@code state} が {@code counting}・{@code running}・{@code none}）。その印の処理をしていなければ {@code none}
     */
    @GetMapping("/progress")
    @ResponseBody
    CsvState progress(@RequestParam(name = CsvWatch.DOWNLOAD_PARAM, required = false) String token,
            HttpServletRequest request) {
        CsvWatch.Progress progress = watch.poll(request.getSession(false), token);
        if (progress == null) {
            return new CsvState("none", 0, 0);
        }
        return new CsvState(progress.total() < 0 ? "counting" : "running", progress.rows(), progress.total());
    }

    /**
     * 処理をキャンセルする（{@code POST /csv/cancel}、ダイアログの「キャンセル」）。
     *
     * <p>キャンセルを記録するだけで、処理は次の区切りのあいだでやめ、処理のリクエストが元の画面に戻す。
     * その印の処理をしていなければ何もしない。
     *
     * @param token   処理の印（{@code dl}）
     * @param request 今のリクエスト（ログインのセッション）
     * @return 204（中身なし）
     */
    @PostMapping("/cancel")
    ResponseEntity<Void> cancel(@RequestParam(name = CsvWatch.DOWNLOAD_PARAM, required = false) String token,
            HttpServletRequest request) {
        CsvWatch.cancel(request.getSession(false), token);
        return ResponseEntity.noContent().build();
    }

    /**
     * 同じ人の処理を、今ほかの画面で動かしているかを返す（{@code GET /csv/busy}）。
     *
     * <p>「前の CSV の処理…が終わるまで…」を出した画面が問い合わせ、動いていなければ赤字を消す（{@code csv-download.js}）。
     *
     * @param user ログインしている人
     * @return 動かしているか
     */
    @GetMapping("/busy")
    @ResponseBody
    CsvBusy busy(CurrentUser user) {
        return new CsvBusy(lock.busy(user.tenant(), user.userId()));
    }

    /**
     * 処理の進み具合（{@link #progress} の応答、JSON）。
     *
     * @param state {@code counting}（行を数えている）・{@code running}（書いている）・{@code none}（その印の処理をしていない）
     * @param rows  書いた行の数
     * @param total 全部の行の数（{@code running} のときだけ）
     */
    record CsvState(String state, long rows, long total) {
    }

    /**
     * 同じ人の処理を動かしているか（{@link #busy} の応答、JSON）。
     *
     * @param busy 動かしていれば {@code true}
     */
    record CsvBusy(boolean busy) {
    }
}
