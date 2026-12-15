package net.mayuzumi.ams.tenant;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 結合テスト用の TenantJdbc。実行する SQL を TenantSqlChecker で確かめ、問題があればエラーにする。
 * 問題は記録しておき、IntegrationTestBase がテストのあとに確かめる（アプリが例外を握りつぶしても見落とさない）。
 * 確かめた SQL は target/tenant-sql-checked.txt に書き出す（どの SQL が確かめられたかを見るため）。
 */
public class CheckingTenantJdbc extends TenantJdbc {

    private static final Path CHECKED_FILE = Path.of("target/tenant-sql-checked.txt");

    // 同じ SQL は 1 回だけ解析する。値は問題の一覧
    private static final ConcurrentHashMap<String, List<String>> CHECKED = new ConcurrentHashMap<>();
    private static final List<String> VIOLATIONS = new ArrayList<>();

    CheckingTenantJdbc(JdbcClient jdbc) {
        super(jdbc);
    }

    @Override
    public JdbcClient.StatementSpec sql(TenantContext tenant, String sql) {
        List<String> problems = CHECKED.computeIfAbsent(sql, CheckingTenantJdbc::check);
        if (!problems.isEmpty()) {
            String message = "テナントの条件に問題があります: " + problems + "\n" + sql;
            synchronized (VIOLATIONS) {
                VIOLATIONS.add(message);
            }
            throw new AssertionError(message);
        }
        return super.sql(tenant, sql);
    }

    private static List<String> check(String sql) {
        List<String> problems = TenantSqlChecker.problems(sql);
        try {
            Files.createDirectories(CHECKED_FILE.getParent());
            Files.writeString(CHECKED_FILE, (problems.isEmpty() ? "OK" : "NG " + problems) + "\n" + sql.strip() + "\n\n",
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return problems;
    }

    /** これまでに見つかった問題を返し、記録を消す */
    public static List<String> takeViolations() {
        synchronized (VIOLATIONS) {
            List<String> out = List.copyOf(VIOLATIONS);
            VIOLATIONS.clear();
            return out;
        }
    }

    /** 確かめた SQL（重複なし） */
    public static Set<String> checkedSql() {
        return Set.copyOf(CHECKED.keySet());
    }

    /** IntegrationTestBase が読み込む設定。アプリの TenantJdbc の代わりにこれを使う */
    @TestConfiguration(proxyBeanMethods = false)
    public static class Config {

        @Bean
        @Primary
        CheckingTenantJdbc checkingTenantJdbc(JdbcClient jdbc) {
            return new CheckingTenantJdbc(jdbc);
        }
    }
}
