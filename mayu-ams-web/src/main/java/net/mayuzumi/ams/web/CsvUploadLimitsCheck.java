package net.mayuzumi.ams.web;

import org.springframework.boot.servlet.autoconfigure.MultipartProperties;
import org.springframework.boot.tomcat.autoconfigure.TomcatServerProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;

/**
 * CSV ファイルのアップロードの上限（{@link CsvUploadLimits}）と、{@code spring.servlet.multipart}・Tomcat の上限が合っているかを、起動のときに確かめる。
 *
 * <p>multipart の上限を超えると、Tomcat が CSRF の欄を読むところで 413 になり、画面にエラーを出せない。そのため、次を守らないと起動を止める。
 * <ul>
 * <li>{@code max-file-size} は、{@code ams.csv.upload} の各対象の {@code max-bytes} のいちばん大きい値より大きい（大きすぎるファイルを、アプリのチェックで画面に出すため）</li>
 * <li>{@code max-request-size} は、そのいちばん大きい {@code max-bytes} の 3 倍以上（確認の画面の「登録」では、ファイルの文字を hidden の欄で送る。
 *     文字は {@code max-bytes} の数まで、UTF-8 で 1 文字 3 バイトまでになる）</li>
 * <li>Tomcat の {@code server.tomcat.max-http-form-post-size}（Tomcat の {@code maxPostSize}）は、{@code max-request-size} 以上か、負の値（上限なし）
 *     （multipart でも、ファイル以外の欄〈確認の画面の {@code csv}、結果の画面の {@code errors}〉の合計にかかる。
 *     超えると、アプリの処理に届く前に 500 になるため。{@code max-request-size} 以上なら、multipart のリクエストでは先に効かない）</li>
 * </ul>
 * <p>multipart の値は、Tomcat が実際に使う値（Spring Boot の {@link MultipartProperties}・{@link TomcatServerProperties}）で比べる。
 * {@code application.yaml} に書いていなければ Spring Boot の既定（ファイル 1 MB・リクエスト 10 MB・{@code max-http-form-post-size} 2 MB）になり、今の上限では起動が止まる。
 * {@code max-http-form-post-size} の 0 は、Spring Boot が Tomcat に渡さないので、Tomcat の既定の 2 MB として比べる。
 * 止めるときは {@link CsvUploadLimitsException} を投げ、ログには {@link CsvUploadLimitsFailureAnalyzer} が理由を出す。
 */
@Component
class CsvUploadLimitsCheck {

    /** {@code max-http-form-post-size} が 0 のときに Tomcat が使う {@code maxPostSize}（Tomcat の {@code Connector} の既定）。 */
    static final DataSize TOMCAT_DEFAULT_MAX_POST_SIZE = DataSize.ofMegabytes(2);

    /**
     * オブジェクトの生成（Spring が呼び出す）。値が合わなければ起動を止める。
     *
     * @param limits    CSV ファイルのアップロードの上限
     * @param multipart {@code spring.servlet.multipart} の設定
     * @param tomcat    {@code server.tomcat} の設定
     * @throws CsvUploadLimitsException 上限が合っていないとき
     */
    CsvUploadLimitsCheck(CsvUploadLimits limits, MultipartProperties multipart, TomcatServerProperties tomcat) {
        check(limits, multipart.getMaxFileSize(), multipart.getMaxRequestSize(), tomcat.getMaxHttpFormPostSize());
    }

    /**
     * 上限が合っているかを確かめる。
     *
     * @param limits         CSV ファイルのアップロードの上限
     * @param maxFileSize    {@code spring.servlet.multipart.max-file-size}
     * @param maxRequestSize {@code spring.servlet.multipart.max-request-size}
     * @param maxFormPost    {@code server.tomcat.max-http-form-post-size}（負の値は上限なし、0 は Tomcat の既定の 2 MB）
     * @throws CsvUploadLimitsException 上限が合っていないとき
     */
    static void check(CsvUploadLimits limits, DataSize maxFileSize, DataSize maxRequestSize, DataSize maxFormPost) {
        DataSize largest = limits.largestMaxBytes();
        long bytes = largest.toBytes();
        if (maxFileSize.toBytes() <= bytes) {
            throw new CsvUploadLimitsException("spring.servlet.multipart.max-file-size（" + CsvUploadLimits.label(maxFileSize)
                    + "）は、ams.csv.upload の max-bytes のいちばん大きい値（" + CsvUploadLimits.label(largest) + "）より大きくしてください。");
        }
        if (maxRequestSize.toBytes() < bytes * 3) {
            throw new CsvUploadLimitsException("spring.servlet.multipart.max-request-size（" + CsvUploadLimits.label(maxRequestSize)
                    + "）は、ams.csv.upload の max-bytes のいちばん大きい値（" + CsvUploadLimits.label(largest) + "）の 3 倍以上にしてください。");
        }
        DataSize postSize = maxFormPost.toBytes() == 0 ? TOMCAT_DEFAULT_MAX_POST_SIZE : maxFormPost;
        if (postSize.toBytes() >= 0 && postSize.toBytes() < maxRequestSize.toBytes()) {
            throw new CsvUploadLimitsException("server.tomcat.max-http-form-post-size（" + CsvUploadLimits.label(postSize)
                    + "）は、spring.servlet.multipart.max-request-size（" + CsvUploadLimits.label(maxRequestSize)
                    + "）以上にしてください（確認の画面の「登録」で送り直すファイルの文字に、この上限もかかります）。");
        }
    }
}
