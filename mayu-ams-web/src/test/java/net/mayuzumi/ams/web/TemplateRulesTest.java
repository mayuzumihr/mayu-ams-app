package net.mayuzumi.ams.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * テンプレート（HTML）の書き方の決まり。
 *
 * <p>CSP（{@link SecurityHeaders#CONTENT_SECURITY_POLICY}）で動かなくなるもの・画面に出てしまうものを、書いた時点で見つける。
 */
class TemplateRulesTest {

    private static final Path TEMPLATES = Path.of("src/main/resources/templates");

    // HTML の中に書いたスクリプト（onclick など、src のない script、javascript: の URL）と、style 属性・style 要素
    private static final Pattern INLINE = Pattern.compile(
            "\\s(th:)?on[a-z]+\\s*=|<script(?![^>]*\\ssrc=|[^>]*\\sth:src=)[^>]*>|javascript:|\\s(th:)?style\\s*=|<style[\\s>]|th:utext",
            Pattern.CASE_INSENSITIVE);

    // 画面に出るコメント（出ないコメントは <!--/* … */-->）
    private static final Pattern VISIBLE_COMMENT = Pattern.compile("<!--(?!/\\*)");

    // ほかのサイトのファイルを読む
    private static final Pattern EXTERNAL = Pattern.compile("(src|href|action)\\s*=\\s*\"(https?:)?//", Pattern.CASE_INSENSITIVE);

    @Test
    void templatesHaveNoInlineScriptStyleVisibleCommentOrExternalFile() throws IOException {
        List<String> found = new ArrayList<>();
        int files = 0;
        try (Stream<Path> paths = Files.walk(TEMPLATES)) {
            for (Path path : paths.filter(p -> p.toString().endsWith(".html")).toList()) {
                files++;
                List<String> lines = Files.readAllLines(path);
                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i);
                    if (INLINE.matcher(line).find() || VISIBLE_COMMENT.matcher(line).find()
                            || EXTERNAL.matcher(line).find()) {
                        found.add(TEMPLATES.relativize(path) + ":" + (i + 1) + " " + line.strip());
                    }
                }
            }
        }
        // テンプレートを読めていること（フォルダーが変わったら、ここで気づく）
        assertThat(files).isGreaterThan(20);
        assertThat(found).isEmpty();
    }
}
