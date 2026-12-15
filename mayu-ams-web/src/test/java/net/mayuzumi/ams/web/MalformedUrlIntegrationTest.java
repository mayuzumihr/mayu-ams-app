package net.mayuzumi.ams.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import net.mayuzumi.ams.IntegrationTestBase;
import net.mayuzumi.ams.tenant.TestLogin;

/**
 * 誤った URL・偽装した URL を送られても、安全に断ること（2026-12-10）。
 *
 * <p>アプリのすべての URL（コントローラーの対応表から読むので、URL を足すと自動で対象に入る）について、
 * URL の中の値（講義コード・日付など）を、ないコード・制御文字・ディレクトリーをさかのぼる形・長すぎる値・SQL や HTML に見える値などに
 * 入れ替え、クエリーにも正しくない値を付けて送る。確かめること：
 * <ul>
 * <li>500 にならない（例外で止まらず、決めた形で断る）</li>
 * <li>エラーの画面に、例外・SQL・クラスの名前などの詳細を出さない</li>
 * <li>書き込みの URL では、DB のどの表も変わらない</li>
 * </ul>
 * 権限・テナントの判定は {@code ScreenBypassIntegrationTest}・{@code TenantIsolationIntegrationTest} で確かめる。
 */
class MalformedUrlIntegrationTest extends IntegrationTestBase {

    /** URL の中の値に入れる、正しくない値（URL に書く形。符号化してある） */
    private static final List<String> BAD_VALUES = List.of(
            "NOPE9", "nope", "%00", "%0d%0aSet-Cookie:%20x=1", "..", "..%2F..%2Fetc%2Fpasswd", "%2e%2e",
            "a".repeat(300), "%27%20OR%20%271%27%3D%271", "%3Cscript%3Ealert(1)%3C%2Fscript%3E", "%E3%81%82",
            "%EF%BC%AC000000001", "L000000001%20", "2026-13-45", "-1", "0", "99999999999999999999", "%20", "new",
            "selected", "%25", "%5C", "1;DROP%20TABLE%20t_users");

    /** URL の中の値の正しい例（クエリーだけを正しくない値にするとき） */
    private static final Map<String, String> GOOD_VALUES = Map.ofEntries(
            Map.entry("lectureCode", "L000000001"), Map.entry("studentCode", "S00000001"), Map.entry("userId", "tch"),
            Map.entry("lectureDate", "2026-10-05"), Map.entry("periodNo", "1"), Map.entry("month", "2026-10"),
            Map.entry("path", "students-summary"), Map.entry("targetType", "LECTURE"), Map.entry("attrNo", "3"),
            Map.entry("valueCode", "K"), Map.entry("nodeCode", "K-D1"), Map.entry("roleCode", "TEACHER"),
            Map.entry("statusCode", "001"), Map.entry("fiscalYear", "2026"), Map.entry("tenantCode", "NEEC"));

    /** どの URL にも付ける、正しくないクエリー（ページ・行数・月・期間・属性・キーワード・印など） */
    private static final String BAD_QUERY = "?page=-1&size=abc&pm=9999-99&from=2026-99-99&to=%00&attr_01=%3Cx%3E"
            + "&attr_03=%27&q=%00%0a&iq=%25&dl=%27%22&run=1&periodCount=-5&scope=evil&expired=%3Cx%3E&failed=1"
            + "&stale=%3Cx%3E&clear=1&page=99999999999";

    /** エラーの画面に出してはいけない文字（例外・SQL・スタックトレースの名残） */
    private static final List<String> LEAKS = List.of("Exception", "java.", "net.mayuzumi", "SQL", "at org.", "Caused by",
            "MariaDB", "MySQL", "t_lectures", "t_users");

    private static final Pattern VARIABLE = Pattern.compile("\\{([^}]+)\\}");

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    private record Route(RequestMethod method, String pattern) {
    }

    private List<Route> routes() {
        Set<String> seen = new TreeSet<>();
        List<Route> routes = new ArrayList<>();
        for (RequestMappingInfo info : mappings.getHandlerMethods().keySet()) {
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            for (String pattern : info.getPatternValues()) {
                if (pattern.startsWith("/error")) {
                    continue;
                }
                for (RequestMethod method : methods.isEmpty() ? Set.of(RequestMethod.GET) : methods) {
                    if (seen.add(method + " " + pattern)) {
                        routes.add(new Route(method, pattern));
                    }
                }
            }
        }
        return routes;
    }

    /** URL の中の値を、名前ごとに決めた値（なければ bad）に入れ替える */
    private static String fill(String pattern, String bad, boolean onlyBad) {
        Matcher m = VARIABLE.matcher(pattern);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String name = m.group(1).replaceAll(":.*", "");
            m.appendReplacement(out, Matcher.quoteReplacement(onlyBad ? bad : GOOD_VALUES.getOrDefault(name, bad)));
        }
        return m.appendTail(out).toString();
    }

    private MockHttpServletResponse send(RequestMethod method, String url) throws Exception {
        var request = method == RequestMethod.POST ? post(URI.create(url)).with(csrf()) : get(URI.create(url));
        return mvc.perform(request.with(TestLogin.as("NEEC", "adm"))).andReturn().getResponse();
    }

    private static void assertSafe(String url, MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).as(url).isLessThan(500);
        if (response.getStatus() >= 400) {
            String body = response.getContentAsString();
            for (String leak : LEAKS) {
                assertThat(body).as("%s のエラーの画面", url).doesNotContain(leak);
            }
        }
        // 正しくない値を入れても、応答のヘッダーを作れない（改行を入れた値）
        assertThat(response.getHeaderNames()).as(url).doesNotContain("x");
        for (String cookie : response.getHeaders("Set-Cookie")) {
            assertThat(cookie).as(url).doesNotStartWith("x=");
        }
    }

    @Test
    void routesAreReadFromTheControllers() {
        // 対応表を読めていること（URL が減ったときも気づくように、おおよその数を確かめる）
        List<Route> routes = routes();
        assertThat(routes.stream().filter(r -> r.method() == RequestMethod.GET)).hasSizeGreaterThan(40);
        assertThat(routes.stream().filter(r -> r.method() == RequestMethod.POST)).hasSizeGreaterThan(55);
    }

    @Test
    void wrongValuesInTheUrlAreRefusedSafely() throws Exception {
        Map<String, String> before = dbFingerprint();
        int sent = 0;
        for (Route route : routes()) {
            boolean hasVariables = VARIABLE.matcher(route.pattern()).find();
            for (String bad : hasVariables ? BAD_VALUES : List.of("")) {
                String url = fill(route.pattern(), bad, true);
                assertSafe(route.method() + " " + url, send(route.method(), url));
                sent++;
            }
        }
        assertThat(sent).isGreaterThan(1000);
        assertThat(dbFingerprint()).as("正しくない URL の送信で DB が変わった").isEqualTo(before);
    }

    @Test
    void wrongQueryValuesAreRefusedSafely() throws Exception {
        Map<String, String> before = dbFingerprint();
        for (Route route : routes()) {
            // 読み取りの URL は正しい値の URL に、書き込みの URL はないコードの URL に、正しくないクエリーを付ける
            // （書き込みの URL を正しい値で送ると、時限の削除などは欄がなくても実行されるため）
            String url = fill(route.pattern(), "NOPE9", route.method() == RequestMethod.POST) + BAD_QUERY;
            assertSafe(route.method() + " " + url, send(route.method(), url));
        }
        assertThat(dbFingerprint()).as("正しくないクエリーの送信で DB が変わった").isEqualTo(before);
    }
}
