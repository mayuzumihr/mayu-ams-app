package net.mayuzumi.ams.lecture;

import java.sql.SQLException;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 1 つのトランザクションで処理し、同時に書き込まれて DB が「やり直して」と返したら、トランザクションごと最初からやり直す。
 *
 * <p>履修者・講義担当・実施日・時限の追加と変更、出席の保存で使う。MariaDB 11.6 からは {@code innodb_snapshot_isolation} が既定で有効なので、
 * 同時に追加すると 1020（読んだあとに行が変わった）になりやすい。MySQL 8.4 にはこの仕組みがないので、
 * 「すでにあるか」を読むところはロックを取って読み（{@code FOR SHARE}）、同時に追加するとデッドロック（1213）になるようにしている。
 * やり直すと、先に書き込まれたものを読んでから処理するので、「すでにある」などの結果になる。
 */
@Component
public class ConflictRetry {

    // MariaDB のエラー番号：1020 読んだあとに行が変わった（innodb_snapshot_isolation）、
    // 1205 ロック待ちの時間切れ、1213 デッドロック
    private static final Set<Integer> RETRY_ERROR_CODES = Set.of(1020, 1205, 1213);

    private final TransactionTemplate transaction;
    // 試す回数（最初の 1 回を含む。ams.db.retry.max-attempts）
    private final int maxAttempts;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param transactionManager トランザクションの管理
     * @param settings           やり直しの設定（{@code ams.db.retry}。試す回数）
     */
    ConflictRetry(PlatformTransactionManager transactionManager, ConflictRetrySettings settings) {
        this.transaction = new TransactionTemplate(transactionManager);
        this.maxAttempts = settings.maxAttempts();
        // いつも新しいトランザクションにする（外にトランザクションがなければ、今までと同じ）。
        // ファイル操作の一括アップロードは、同じ人のロックを持つ外のトランザクションの中から、講義ごとに呼ぶ（2026-12-02）
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * 処理を 1 つのトランザクションで行い、同時に書き込まれたためのエラーなら、少し待ってやり直す（最初の 1 回を含めて {@code ams.db.retry.max-attempts} 回まで。今は 5 回）。
     *
     * <p>いつも新しいトランザクションで行う（外にトランザクションがあっても、入らずに別に行う。入ると、やり直せなくなるため）。
     * 呼ぶ側のメソッドには、今までどおり {@code @Transactional} を付けない。
     *
     * @param <T>  処理の結果の型
     * @param work トランザクションの中で行う処理（やり直すと、もう一度呼ぶ）
     * @return 処理の結果
     * @throws DataAccessException やり直しても通らないエラーのとき、やり直しの回数を超えたとき
     */
    public <T> T inTransaction(Supplier<T> work) {
        for (int attempt = 1;; attempt++) {
            try {
                return transaction.execute(status -> work.get());
            } catch (DataAccessException e) {
                if (attempt >= maxAttempts || !isConflict(e)) {
                    throw e;
                }
                waitBeforeRetry(attempt);
            }
        }
    }

    /**
     * やり直せば通る DB のエラーかを判定する（同時に書き込まれたためのもの）。
     *
     * @param e DB のエラー
     * @return ロックの失敗・主キーの重複・MariaDB の 1020・1205・1213 なら {@code true}。外部キーなど、やり直しても通らないものは {@code false}
     */
    static boolean isConflict(DataAccessException e) {
        if (e instanceof PessimisticLockingFailureException || e instanceof DuplicateKeyException) {
            return true;
        }
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && RETRY_ERROR_CODES.contains(sql.getErrorCode())) {
                return true;
            }
        }
        return false;
    }

    // 同時に来た人とまた同じ時にやり直さないように、少しずらして待つ
    private static void waitBeforeRetry(int attempt) {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(10, 50) * attempt);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("やり直しを待つあいだに中断されました", e);
        }
    }
}
