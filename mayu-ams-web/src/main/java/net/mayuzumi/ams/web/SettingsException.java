package net.mayuzumi.ams.web;

import java.time.Duration;

import org.springframework.util.unit.DataSize;

/**
 * {@code application.yaml} の {@code ams} の設定に不備があるときの例外。
 *
 * <p>設定を読む record（{@code CsvJobSettings}・{@code LoginSettings} など）が起動のときに投げ、アプリの起動を止める。
 * ログには {@link SettingsFailureAnalyzer} が、スタックトレースの代わりに理由と直し方を見やすく出す。
 * CSV ファイルのアップロードの上限は、multipart の値との関係も確かめるので、別の {@link CsvUploadLimitsException} を使う。
 */
public class SettingsException extends IllegalStateException {

    private static final long serialVersionUID = 1L;

    /**
     * オブジェクトの生成（設定を読む record と、このクラスの確かめるメソッドが呼び出す）。
     *
     * @param message 不備の内容（どの設定をどう直すか）
     */
    public SettingsException(String message) {
        super(message);
    }

    /**
     * 数が 1 以上かを確かめる。
     *
     * @param name  設定の名前（{@code ams.lectures.students.max-add} など。ログに出す）
     * @param value 設定の値（書いていなければ 0）
     * @return {@code value}
     * @throws SettingsException 0 以下のとき
     */
    public static int positive(String name, int value) {
        if (value <= 0) {
            throw new SettingsException(name + " は、書いて、1 以上にしてください（今の値：" + value + "。書いていなければ 0）。");
        }
        return value;
    }

    /**
     * 時間が 0 より長いかを確かめる。
     *
     * @param name  設定の名前（{@code ams.login.max-duration} など。ログに出す）
     * @param value 設定の値（書いていなければ {@code null}）
     * @return {@code value}
     * @throws SettingsException 書いていないか、0 以下のとき
     */
    public static Duration positive(String name, Duration value) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new SettingsException(name + " は、書いて、0 より長くしてください（今の値：" + (value == null ? "なし" : value) + "）。");
        }
        return value;
    }

    /**
     * 大きさが 0 より大きいかを確かめる。
     *
     * @param name  設定の名前（{@code ams.csv.job.max-file-size} など。ログに出す）
     * @param value 設定の値（書いていなければ {@code null}）
     * @return {@code value}
     * @throws SettingsException 書いていないか、0 以下のとき
     */
    public static DataSize positive(String name, DataSize value) {
        if (value == null || value.toBytes() <= 0) {
            throw new SettingsException(name + " は、書いて、0 より大きくしてください（今の値：" + (value == null ? "なし" : value) + "）。");
        }
        return value;
    }

    /**
     * まとまり（ブロック）が書いてあるかを確かめる。
     *
     * @param <T>   まとまりの型
     * @param name  まとまりの名前（{@code ams.csv.job.chunk} など。ログに出す）
     * @param value まとまりの値（中の値を 1 つも書いていなければ {@code null}）
     * @return {@code value}
     * @throws SettingsException 書いていないとき
     */
    public static <T> T required(String name, T value) {
        if (value == null) {
            throw new SettingsException(name + " を書いてください。");
        }
        return value;
    }
}
