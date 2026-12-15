package net.mayuzumi.ams.csvjob;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.web.CsvUpload;
import net.mayuzumi.ams.web.CsvUploadLimits;

/**
 * 重い CSV（出席率リストの CSV・出席の一括ダウンロード）を作って送る流れ（2026-12-04 に、2 つのコントローラーからまとめた）。
 *
 * <p>流れ：
 * <ol>
 *   <li>同じ人の処理が動いていれば、作らない（{@link CsvUserLock}。「前の CSV の処理…」）</li>
 *   <li>同時に作る数の枠を取る（{@link CsvLimiter}。取れなければ「混み合っている…」）</li>
 *   <li>進み具合のダイアログとのやりとりを始める（{@link CsvWatch}。URL の {@code dl} があるときだけ）</li>
 *   <li>一時ファイル（{@code java.io.tmpdir}。Cloud Run ではメモリーの上）に、呼ぶ側の {@link Body} が行を書く</li>
 *   <li>最後まで書けたら、大きさの上限（{@code ams.csv.job.max-file-size}）を確かめ、{@code dl} と同じ値の cookie を付けて送る（画面がダイアログを閉じる）</li>
 * </ol>
 *
 * <p>長さ（Content-Length）は付けず、少しずつ（chunked）送る（2026-12-07。前は付けていたが、Cloud Run は長さを付けた応答を 32 MiB までしか返さず、
 * 約 85 MB の出席の一括ダウンロードが、作り終えたあとで 500 になった）。ファイルは最後まで書いてから送るので、途中までのファイルは送らない。
 * 長さを付けないので、ブラウザーのダウンロードには全体の大きさ・残り時間が出ない。
 *
 * <p>途中までのファイルは送らない。書いている途中で失敗したら（DB のエラーなど）ログ（ERROR）に残し、「CSV を作成できませんでした…」を返す。
 * 一時ファイルは、送り終えたら（失敗したとき・ブラウザーとの接続が切れたときも）必ず消す。送るときは DB の接続を使わない。
 * 作れなかったときは、呼ぶ側が条件の画面に戻して理由を赤字で出す（{@link Refusal}）。
 */
@Component
public class CsvDownload {

    private static final Logger log = LoggerFactory.getLogger(CsvDownload.class);

    /** 書いている途中で失敗したときの文。 */
    public static final String FAILED = "CSV を作成できませんでした。もう一度押してください。";

    /** 時間内に終わらないので途中でやめたときの文。 */
    public static final String TOO_SLOW = "時間がかかりすぎるため、CSV の作成を途中でやめました。条件を絞ってから、もう一度押してください。";

    /** 「キャンセル」でやめたときの文。 */
    public static final String CANCELED = "CSV の作成をキャンセルしました。";

    /** 画面からの問い合わせが途切れたのでやめたときの文。 */
    public static final String ABANDONED = "画面からの応答が途切れたため、CSV の作成を途中でやめました。もう一度押してください。";

    /** ほかに何も動いていなくてもメモリーが足りないときの文。 */
    public static final String TOO_LARGE = "CSV が大きすぎるため、作成できません（メモリーが足りません）。条件を絞ってから、もう一度押してください。";

    /**
     * CSV 1 つの大きさの上限を超えるときの文を返す（2026-12-07）。
     *
     * @param maxFileSize 大きさの上限（{@code ams.csv.job.max-file-size}）
     * @return 画面に出す文
     */
    public static String overFileLimit(DataSize maxFileSize) {
        return "CSV が大きすぎるため、作成できません（" + CsvUploadLimits.label(maxFileSize)
                + " まで）。条件を絞るか、期間を分けてから、もう一度押してください。";
    }

    /**
     * 一時ファイルに CSV を書く処理（呼ぶ側が、リポジトリーの「同じ人のロックを取って読む」メソッドを呼ぶ）。
     */
    @FunctionalInterface
    public interface Body {

        /**
         * CSV を書く（BOM と見出しも書く）。
         *
         * @param out      一時ファイル（UTF-8）
         * @param permit   同時に作る数の印（メモリーの予約 {@link CsvAdmission.Permit#reserve} に使う）
         * @param progress 進み具合を受け取るもの（ダイアログとのやりとりで包んだもの。リポジトリーに渡す）
         * @return 書いた結果
         * @throws IOException 書き込めなかったとき
         */
        CsvRun write(Writer out, CsvAdmission.Permit permit, CsvProgress progress) throws IOException;
    }

    /**
     * 作れなかった理由（呼ぶ側が条件の画面に戻して出す）。
     *
     * @param message  画面に出す文
     * @param userBusy 同じ人のほかの処理が動いていたか（画面が、その処理が終わったら赤字を消す。{@code csvUserBusy}）
     */
    public record Refusal(String message, boolean userBusy) {
    }

    private final CsvLimiter limiter;
    private final CsvWatch watch;
    private final CsvUserLock lock;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param limiter 同時に作る数の枠
     * @param watch   進み具合のダイアログとのやりとり
     * @param lock    同じ人の処理を同時に 1 つにするロック
     */
    CsvDownload(CsvLimiter limiter, CsvWatch watch, CsvUserLock lock) {
        this.limiter = limiter;
        this.watch = watch;
        this.lock = lock;
    }

    /**
     * CSV を作って送る。
     *
     * @param kind       処理の種類（枠とログ）
     * @param tenant     ログインしている人のテナント
     * @param userId     ログインしている人のユーザー ID（同じ人のロック）
     * @param fileName   ダウンロードのファイル名
     * @param tempPrefix 一時ファイルの名前の先頭
     * @param token      URL の {@code dl}（なければ {@code null}）
     * @param request    今のリクエスト（ログインのセッション・https か）
     * @param response   応答（送ったときだけ書く）
     * @param body       一時ファイルに CSV を書く処理
     * @return 送ったら空。作れなかったら、その理由
     * @throws IOException 一時ファイルを作れなかったとき、送れなかったとき
     */
    public Optional<Refusal> send(CsvKind kind, TenantContext tenant, String userId, String fileName, String tempPrefix,
            String token, HttpServletRequest request, HttpServletResponse response, Body body) throws IOException {
        // 同じ人が続けて押したときは、「混み合っている」ではなく、前の処理を待つように出す
        if (lock.busy(tenant, userId)) {
            return Optional.of(new Refusal(CsvMessages.USER_BUSY_CSV, true));
        }
        CsvAdmission.Permit permit = limiter.tryAcquire(kind);
        if (permit == null) {
            return Optional.of(new Refusal(CsvMessages.BUSY_CSV, false));
        }
        try (permit; CsvWatch.Watch watching = watch.start(request, token)) {
            Path file = Files.createTempFile(tempPrefix, ".csv");
            try {
                CsvRun result;
                try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                    result = body.write(out, permit, watching.wrap(permit));
                } catch (RuntimeException | IOException e) {
                    log.error("{}を作れませんでした", kind.logName(), e);
                    return Optional.of(new Refusal(FAILED, false));
                }
                Optional<Refusal> refused = refusal(kind, result, watching.stopped(), limiter.maxFileSize());
                if (refused.isPresent()) {
                    return refused;
                }
                long size = Files.size(file);
                if (size > limiter.maxFileSize().toBytes()) {
                    // 見積もりのない CSV（出席率リスト）と、見積もりより大きくなった CSV は、作ったあとで断る
                    log.info("{}を送りませんでした（理由：CSV の大きさの上限を超えた、{} MB）", kind.logName(), size / (1024 * 1024));
                    return Optional.of(new Refusal(overFileLimit(limiter.maxFileSize()), false));
                }
                permit.generated(size);
                CsvUpload.attachmentHeaders(response, fileName);
                if (CsvWatch.validToken(token)) {
                    response.addHeader(HttpHeaders.SET_COOKIE, CsvWatch.downloadCookie(token, request.isSecure()));
                }
                // 長さは付けない（chunked。Cloud Run の 1 回の応答の上限 32 MiB にかからないため）
                Files.copy(file, response.getOutputStream());
                response.flushBuffer();
                return Optional.empty();
            } finally {
                Files.deleteIfExists(file);
            }
        }
    }

    // 書いた結果から、作れなかった理由を決める（最後まで書けたら空）
    private static Optional<Refusal> refusal(CsvKind kind, CsvRun result, CsvWatch.Stop stop, DataSize maxFileSize) {
        return switch (result) {
            case DONE -> Optional.empty();
            case USER_BUSY -> Optional.of(new Refusal(CsvMessages.USER_BUSY_CSV, true));
            case NO_ROOM -> Optional.of(new Refusal(CsvMessages.BUSY_CSV, false));
            case TOO_LARGE -> Optional.of(new Refusal(TOO_LARGE, false));
            case OVER_FILE_LIMIT -> Optional.of(new Refusal(overFileLimit(maxFileSize), false));
            case STOPPED -> {
                if (stop != null) {
                    // だれの CSV かは書かない（ほかのログと同じ）
                    log.info("{}を途中でやめました（理由：{}）", kind.logName(),
                            stop == CsvWatch.Stop.CANCELED ? "キャンセル" : "画面からの問い合わせが途切れた");
                }
                yield Optional.of(new Refusal(stop == CsvWatch.Stop.CANCELED ? CANCELED
                        : stop == CsvWatch.Stop.ABANDONED ? ABANDONED : TOO_SLOW, false));
            }
        };
    }
}
