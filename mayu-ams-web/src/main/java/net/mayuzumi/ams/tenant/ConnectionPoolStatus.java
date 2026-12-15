package net.mayuzumi.ams.tenant;

import javax.sql.DataSource;

import org.springframework.stereotype.Component;

import com.zaxxer.hikari.HikariDataSource;

/**
 * DB の接続をためておく仕組み（Hikari）の、今の状態を教える。
 *
 * <p>CSV の処理を同時にする数の上限（{@code csvjob} パッケージの {@code CsvLimiter}）が、
 * 接続の数（上限の天井は、その半分）を見るのに使う。
 * {@link DataSource} を読めるのは tenant パッケージだけなので、ここに置く（テナントのデータは読まない）。
 * Hikari でない DataSource のときは、接続の数を {@value #DEFAULT_MAX_CONNECTIONS} とする。
 */
@Component
public class ConnectionPoolStatus {

    /** Hikari でない DataSource のときの接続の数（Hikari の既定値と同じ）。 */
    static final int DEFAULT_MAX_CONNECTIONS = 10;

    private final DataSource dataSource;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param dataSource アプリの DataSource
     */
    ConnectionPoolStatus(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    /**
     * このインスタンスが持てる DB の接続の数を返す。
     *
     * @return 接続の数の上限（{@code maximum-pool-size}）
     */
    public int maxConnections() {
        if (dataSource instanceof HikariDataSource hikari) {
            return hikari.getMaximumPoolSize();
        }
        return DEFAULT_MAX_CONNECTIONS;
    }
}
