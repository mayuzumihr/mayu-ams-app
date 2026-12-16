package net.mayuzumi.ams.accesslog;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.tenant.Permission;
import net.mayuzumi.ams.tenant.TenantCalendar;

/**
 * アクセスログの画面（{@code GET /access-logs}）。システム管理者（{@link Permission#ACCESS_LOGS_VIEW}）だけ。
 *
 * <p>期間（初期値は今日までの 30 日）の利用状況（日ごとのログイン・訪問・ユーザー・閲覧・変更の数、ログインのボタンごとの数、
 * よく見られた画面）と、記録の一覧（新しい順に {@value #LIST_LIMIT} 件まで。ユーザー ID・種類で絞れる）を出す。
 */
@Controller
class AccessLogController {

    /** 一覧に出す最大の数。 */
    static final int LIST_LIMIT = 300;

    /** よく見られた画面に出す数。 */
    static final int TOP_SCREENS = 15;

    /** 期間の初期値の日数（今日を含む）。 */
    static final int DEFAULT_DAYS = 30;

    /** 指定できる期間の最大の日数。 */
    static final int MAX_DAYS = 366;

    private final AccessLogRepository logs;
    private final TenantCalendar calendar;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param logs     アクセスログの読み書き
     * @param calendar 今日の日付（DB の日本時間）
     */
    AccessLogController(AccessLogRepository logs, TenantCalendar calendar) {
        this.logs = logs;
        this.calendar = calendar;
    }

    /**
     * 種類の選択肢の 1 つ。
     *
     * @param value 値（空は「すべて」）
     * @param label 画面に出す名前
     */
    record TypeOption(String value, String label) {
    }

    /**
     * アクセスログの画面を出す。
     *
     * <p>日付が正しくないとき・開始日が終了日より後のとき・{@value #MAX_DAYS} 日を超えるときは、初期値の期間にしてメッセージを出す。
     *
     * @param user   ログインしている人
     * @param from   開始日（yyyy-MM-dd。なければ今日の {@value #DEFAULT_DAYS} 日前から）
     * @param to     終了日（yyyy-MM-dd。なければ今日）
     * @param userId ユーザー ID で絞る（なければすべて）
     * @param type   種類で絞る（LOGIN / VIEW / CHANGE。なければすべて）
     * @param model  画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws net.mayuzumi.ams.web.ForbiddenException アクセスログを見られない立場のとき
     */
    @GetMapping("/access-logs")
    String show(CurrentUser user, @RequestParam(required = false) String from, @RequestParam(required = false) String to,
            @RequestParam(required = false) String userId, @RequestParam(required = false) String type, Model model) {
        user.require(Permission.ACCESS_LOGS_VIEW);
        LocalDate today = calendar.today(user.tenant());
        LocalDate defaultFrom = today.minusDays(DEFAULT_DAYS - 1);
        LocalDate fromDate = parse(from, defaultFrom);
        LocalDate toDate = parse(to, today);
        if (fromDate == null || toDate == null || fromDate.isAfter(toDate)
                || ChronoUnit.DAYS.between(fromDate, toDate) >= MAX_DAYS) {
            model.addAttribute("message", "期間の指定が正しくないため、今日までの " + DEFAULT_DAYS + " 日にしました（最長 "
                    + MAX_DAYS + " 日。日付は yyyy-MM-dd）。");
            fromDate = defaultFrom;
            toDate = today;
        }
        String userFilter = userId == null || userId.isBlank() ? null : userId.strip();
        AccessEventType typeFilter = AccessEventType.parse(type);

        model.addAttribute("from", fromDate);
        model.addAttribute("to", toDate);
        model.addAttribute("userId", userFilter);
        model.addAttribute("type", typeFilter == null ? "" : typeFilter.name());
        model.addAttribute("typeOptions", typeOptions());
        model.addAttribute("daily", logs.daily(user.tenant(), fromDate, toDate));
        model.addAttribute("logins", logs.loginsByIdp(user.tenant(), fromDate, toDate));
        model.addAttribute("screens", logs.topScreens(user.tenant(), fromDate, toDate, TOP_SCREENS));
        model.addAttribute("rows", logs.find(user.tenant(), fromDate, toDate, userFilter, typeFilter, LIST_LIMIT));
        model.addAttribute("listLimit", LIST_LIMIT);
        return "access-logs";
    }

    private static List<TypeOption> typeOptions() {
        return List.of(new TypeOption("", "すべて"),
                new TypeOption(AccessEventType.LOGIN.name(), AccessEventType.LOGIN.label()),
                new TypeOption(AccessEventType.VIEW.name(), AccessEventType.VIEW.label()),
                new TypeOption(AccessEventType.CHANGE.name(), AccessEventType.CHANGE.label()));
    }

    // 空なら初期値、正しくない日付なら null
    private static LocalDate parse(String value, LocalDate defaultValue) {
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        try {
            return LocalDate.parse(value.strip());
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
