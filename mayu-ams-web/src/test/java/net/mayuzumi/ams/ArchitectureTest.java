package net.mayuzumi.ams;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.codeUnits;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import org.springframework.cache.annotation.Cacheable;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.annotation.MergedAnnotations;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.tenant.Role;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.tenant.TenantJdbc;

@AnalyzeClasses(packages = "net.mayuzumi.ams", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    // DB に直接アクセスできるのは tenant パッケージだけ。ほかは TenantJdbc を通す
    @ArchTest
    static final ArchRule db_access_only_in_tenant_package = noClasses()
            .that().resideOutsideOfPackage("net.mayuzumi.ams.tenant..")
            .should().dependOnClassesThat().haveNameMatching(
                    "org\\.springframework\\.jdbc\\.core\\.(JdbcTemplate|simple\\.JdbcClient|namedparam\\.NamedParameterJdbcTemplate)"
                    + "|javax\\.sql\\.DataSource"
                    + "|java\\.sql\\.(Connection|DriverManager|Statement|PreparedStatement)")
            .because("テナントの条件の書き忘れを防ぐため、DB へのアクセスは TenantJdbc を通す");

    // テナントのデータをキャッシュすると、別のテナントに見えるおそれがある
    @ArchTest
    static final ArchRule no_cacheable = noMethods()
            .should().beAnnotatedWith(Cacheable.class)
            .because("テナントのデータはキャッシュしない");

    // 立場でできることは Permission の名前で聞く（CurrentUser.can・require）。立場の列を読めるのは tenant パッケージ（Role.can・Role.maxLevel）だけ。
    // 立場の設定の画面は、Role ではなく自分の RoleRow で列を編集する。テンプレートはここでは確かめられない
    @ArchTest
    static final ArchRule role_columns_are_read_only_in_tenant_package = noClasses()
            .that().resideOutsideOfPackage("net.mayuzumi.ams.tenant..")
            .should().callMethod(Role.class, "permissionLevel")
            .orShould().callMethod(Role.class, "managesInstructors")
            .orShould().callMethod(Role.class, "assignableAsInstructor")
            .because("権限レベルと操作の対応は Role.maxLevel の 1 か所だけに書く");

    // ---------- テナントは引数で受け取る ----------

    // TenantJdbc.sql を呼ぶメソッド（ラムダも）は、テナントを引数で受け取る。フィールドや static な値からテナントを取らない
    @ArchTest
    static final ArchRule tenant_jdbc_callers_take_tenant_context = codeUnits()
            .that(callTenantJdbcSql())
            .should(haveParameter(TenantContext.class))
            .because("テナントはログインから決まり、リポジトリのメソッドの引数で受け取る");

    // TenantContext をフィールドに持てるのは tenant パッケージ（ログインしている人）だけ。部品にテナントを覚えさせない
    @ArchTest
    static final ArchRule no_tenant_context_fields = noFields()
            .that().areDeclaredInClassesThat().resideOutsideOfPackage("net.mayuzumi.ams.tenant..")
            .should().haveRawType(TenantContext.class)
            .because("テナントはリクエストごとに引数で渡す（部品は全テナントで共有される）");

    // ---------- テナントを画面の入力から決めない ----------

    // 画面の入力（クエリー・フォーム・URL・ヘッダー・cookie）の名前に tenant を使わない。ログインの画面（tenant パッケージ）だけは別
    @ArchTest
    static final ArchRule no_tenant_from_request = methods()
            .that().areDeclaredInClassesThat().resideOutsideOfPackage("net.mayuzumi.ams.tenant..")
            .and().areDeclaredInClassesThat().areMetaAnnotatedWith(Controller.class)
            .should(notTakeTenantFromRequest())
            .because("テナントはログインからだけ決まり、画面の入力からは決めない");

    // TenantContext・CurrentUser の引数に @ModelAttribute などを付けない（付けるとリクエストの値で作られてしまう）
    @ArchTest
    static final ArchRule login_arguments_are_not_bound = methods()
            .that().areDeclaredInClassesThat().areMetaAnnotatedWith(Controller.class)
            .should(notAnnotateLoginArguments())
            .because("TenantContext・CurrentUser は TenantArgumentResolver がログインの情報から渡す");

    // ---------- 部品に、テナントのデータを覚える場所を作らない ----------

    @ArchTest
    static final ArchRule no_thread_local = noClasses()
            .should().dependOnClassesThat().areAssignableTo(ThreadLocal.class)
            .because("テナントやテナントのデータをスレッドに覚えさせない（引数で渡す）");

    @ArchTest
    static final ArchRule static_fields_are_final = fields()
            .that().areStatic()
            .and().haveNameNotMatching("\\$SWITCH_TABLE\\$.*")
            .should().beFinal()
            .because("static な値は全テナントで共有される");

    // 部品（@Component・@Controller・@Repository など）は 1 つを全テナントで共有するので、書き換えられるフィールドや、
    // Map・List などの入れ物のフィールドを持たない（キャッシュの代わりになる）。ログインの部品（tenant パッケージ）は別
    @ArchTest
    static final ArchRule beans_have_no_mutable_state = fields()
            .that().areDeclaredInClassesThat().areMetaAnnotatedWith(Component.class)
            .and().areDeclaredInClassesThat().resideOutsideOfPackage("net.mayuzumi.ams.tenant..")
            .and().areNotStatic()
            .should().beFinal()
            .andShould().notHaveRawType(DescribedPredicate.describe("a Map or Collection",
                    (JavaClass type) -> type.isAssignableTo(Map.class) || type.isAssignableTo(Collection.class)))
            .because("部品にテナントのデータを覚えさせると、別のテナントに見えるおそれがある");

    private static DescribedPredicate<JavaCodeUnit> callTenantJdbcSql() {
        return DescribedPredicate.describe("call TenantJdbc.sql", codeUnit -> !codeUnit.getOwner().isEquivalentTo(TenantJdbc.class)
                && codeUnit.getMethodCallsFromSelf().stream()
                        .anyMatch(call -> call.getTargetOwner().isEquivalentTo(TenantJdbc.class)
                                && call.getName().equals("sql")));
    }

    private static ArchCondition<JavaCodeUnit> haveParameter(Class<?> type) {
        return new ArchCondition<>("have a parameter of type " + type.getSimpleName()) {
            @Override
            public void check(JavaCodeUnit codeUnit, ConditionEvents events) {
                boolean ok = codeUnit.getRawParameterTypes().stream().anyMatch(p -> p.isEquivalentTo(type));
                events.add(new SimpleConditionEvent(codeUnit, ok,
                        codeUnit.getFullName() + " は " + type.getSimpleName() + " を引数で受け取らずに TenantJdbc.sql を呼んでいる"));
            }
        };
    }

    // リクエストの値を受け取る注釈
    private static final String[] REQUEST_ANNOTATIONS = {
            "org.springframework.web.bind.annotation.RequestParam",
            "org.springframework.web.bind.annotation.PathVariable",
            "org.springframework.web.bind.annotation.RequestHeader",
            "org.springframework.web.bind.annotation.CookieValue",
            "org.springframework.web.bind.annotation.MatrixVariable",
            "org.springframework.web.bind.annotation.ModelAttribute",
            "org.springframework.web.bind.annotation.RequestAttribute",
            "org.springframework.web.bind.annotation.SessionAttribute" };

    private static ArchCondition<JavaMethod> notTakeTenantFromRequest() {
        return new ArchCondition<>("not take a tenant from the request") {
            @Override
            public void check(JavaMethod javaMethod, ConditionEvents events) {
                Method method = javaMethod.reflect();
                // URL に {tenant…} を入れない
                RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                RequestMapping typeMapping = AnnotatedElementUtils.findMergedAnnotation(method.getDeclaringClass(),
                        RequestMapping.class);
                Stream.concat(paths(mapping), paths(typeMapping))
                        .filter(path -> path.toLowerCase(Locale.ROOT).contains("tenant"))
                        .forEach(path -> events.add(SimpleConditionEvent.violated(javaMethod,
                                javaMethod.getFullName() + " の URL にテナントがある: " + path)));
                for (Parameter parameter : method.getParameters()) {
                    for (Annotation annotation : parameter.getAnnotations()) {
                        if (!Stream.of(REQUEST_ANNOTATIONS).anyMatch(annotation.annotationType().getName()::equals)) {
                            continue;
                        }
                        String name = MergedAnnotations.from(parameter).get(annotation.annotationType())
                                .getValue("value", String.class).filter(v -> !v.isEmpty())
                                .orElse(parameter.getName());
                        if (name.toLowerCase(Locale.ROOT).contains("tenant")) {
                            events.add(SimpleConditionEvent.violated(javaMethod,
                                    javaMethod.getFullName() + " がリクエストの " + name + " を受け取っている"));
                        }
                    }
                }
            }
        };
    }

    private static Stream<String> paths(RequestMapping mapping) {
        return mapping == null ? Stream.empty() : Stream.of(mapping.path());
    }

    private static ArchCondition<JavaMethod> notAnnotateLoginArguments() {
        return new ArchCondition<>("not annotate TenantContext or CurrentUser parameters") {
            @Override
            public void check(JavaMethod javaMethod, ConditionEvents events) {
                if (javaMethod.getModifiers().contains(JavaModifier.SYNTHETIC)) {
                    return;
                }
                for (Parameter parameter : javaMethod.reflect().getParameters()) {
                    Class<?> type = parameter.getType();
                    if ((type == TenantContext.class || type == CurrentUser.class) && parameter.getAnnotations().length > 0) {
                        events.add(SimpleConditionEvent.violated(javaMethod,
                                javaMethod.getFullName() + " の " + type.getSimpleName() + " に注釈がある"));
                    }
                }
            }
        };
    }
}
