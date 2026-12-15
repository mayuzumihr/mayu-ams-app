package net.mayuzumi.ams.tenant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * テナントの学籍番号・講義コードのルール（{@code t_tenants}）を読む。
 *
 * <p>設定の変更がすぐ反映されるように、入力をチェックするたびに読む（テナントのデータはキャッシュしない）。
 * 設定（{@code student_code_lengths}・{@code lecture_code_lengths}）の読み方は {@link CodeRule#parse(String)}。
 * 設定が正しくなければ、ログに書き、どのコードも通さないルール（{@link CodeRule#invalid()}）にする。
 */
@Component
public class CodeRuleDirectory {

    /**
     * テナントの学籍番号と講義コードのルール。
     *
     * @param studentCode 学籍番号のルール
     * @param lectureCode 講義コードのルール
     */
    public record CodeRules(CodeRule studentCode, CodeRule lectureCode) {
    }

    private static final Logger log = LoggerFactory.getLogger(CodeRuleDirectory.class);

    private final TenantJdbc db;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db DB の入口
     */
    CodeRuleDirectory(TenantJdbc db) {
        this.db = db;
    }

    /**
     * テナントの学籍番号と講義コードのルールを読む。
     *
     * @param tenant ログインしている人のテナント
     * @return 2 つのルール
     */
    public CodeRules find(TenantContext tenant) {
        return db.sql(tenant, """
                SELECT student_code_lengths, lecture_code_lengths
                  FROM t_tenants
                 WHERE tenant_code = :tenant
                """)
                .query((rs, n) -> new CodeRules(
                        rule(tenant, "student_code_lengths", rs.getString("student_code_lengths")),
                        rule(tenant, "lecture_code_lengths", rs.getString("lecture_code_lengths"))))
                .single();
    }

    private static CodeRule rule(TenantContext tenant, String column, String setting) {
        return CodeRule.parse(setting).orElseGet(() -> {
            log.warn("t_tenants.{} の設定が正しくありません（テナント {}）。どのコードも通しません", column, tenant.tenantCode());
            return CodeRule.invalid();
        });
    }

    /**
     * テナントの学籍番号のルールを読む。
     *
     * @param tenant ログインしている人のテナント
     * @return 学籍番号のルール
     */
    public CodeRule studentCode(TenantContext tenant) {
        return find(tenant).studentCode();
    }

    /**
     * テナントの講義コードのルールを読む。
     *
     * @param tenant ログインしている人のテナント
     * @return 講義コードのルール
     */
    public CodeRule lectureCode(TenantContext tenant) {
        return find(tenant).lectureCode();
    }
}
