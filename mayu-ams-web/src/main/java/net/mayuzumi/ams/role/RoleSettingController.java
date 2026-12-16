package net.mayuzumi.ams.role;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import net.mayuzumi.ams.attribute.AttributeDefinition;
import net.mayuzumi.ams.attribute.AttributeRepository;
import net.mayuzumi.ams.attribute.AttributeTarget;
import net.mayuzumi.ams.role.RoleSettingRepository.RoleRow;
import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.tenant.Permission;
import net.mayuzumi.ams.tenant.PermissionLevel;
import net.mayuzumi.ams.tenant.Role;
import net.mayuzumi.ams.web.BulkDelete;
import net.mayuzumi.ams.web.FormText;
import net.mayuzumi.ams.web.NotFoundException;

/**
 * 立場の設定の画面（{@code /settings/roles}）。名前・表示順と、立場でできること（権限レベル・講義担当者を操作できるか・講義を担当することができるか）を決める。
 *
 * <p>扱えるのは、設定を扱える立場（{@link Permission#SETTINGS_MANAGE}。システム管理者）だけで、ほかは 403。
 * 権限レベル（{@link PermissionLevel}。1〜6）は 1 つ選ぶだけで、上のレベルは下のレベルのできることをすべて持つ。
 * 管理者がいなくならないように、自分の立場の権限レベルは「1：すべてのメニュー」から変えられない。
 * 講義担当になっているユーザーがいる立場は「講義を担当することができる」を外せない。ユーザーがいる立場は削除できない。
 * レベルの範囲は、DB の確認制約（{@code chk_user_roles_level}）と同じ決まりで、画面でも拒む。
 *
 * <p>出席率リスト ①〜④ で必ず選ぶ属性の範囲（{@code attr_no} が 1〜この値。0 は指定なし）もここで決める。
 * 選択肢は属性の定義（①② は学生、③④ は講義）から {@code attr_no} の順に作る（表示順 {@code display_order} は使わない）。
 */
@Controller
@RequestMapping("/settings/roles")
class RoleSettingController {

    private static final Pattern ROLE_CODE = Pattern.compile("[A-Za-z0-9_-]{1,20}");
    private static final int NAME_MAX = 50;
    private static final int ORDER_MAX = 255;
    /** 指定する属性の範囲の上限（{@code attr_no} は 1〜10）。 */
    private static final int REQUIRED_MAX = 10;
    /** 立場を追加するときの、指定する属性の範囲の初期値（1：年度）。 */
    private static final int REQUIRED_DEFAULT = 1;

    // レベル 4〜6 の役割に「講義担当者を操作できる」を付けたときに起きること（保存のメッセージの注意と、チェックしたときのダイアログで同じ文）
    private static final String INSTRUCTOR_MANAGE_RISK = "見られる講義に自分やほかの人を講義担当として足すことができます。"
            + "足された人は、その講義を担当の講義として扱えるので、権限レベル 4・5 の人なら出席なども変えられるようになります。";

    /** 「講義担当者を操作できる」をチェックしたときのダイアログの文（{@code static/js/role-settings.js} が出す）。 */
    static final String INSTRUCTOR_MANAGE_CONFIRM = "「講義担当者を操作できる」を付けると、この役割の人は、"
            + INSTRUCTOR_MANAGE_RISK + "\n\nチェックを付けますか？";

    private final RoleSettingRepository roles;
    private final AttributeRepository attributes;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param roles      立場の設定のリポジトリ
     * @param attributes 属性の定義を読むリポジトリ（必ず選ぶ属性の範囲の選択肢に使う）
     */
    RoleSettingController(RoleSettingRepository roles, AttributeRepository attributes) {
        this.roles = roles;
        this.attributes = attributes;
    }

    /**
     * 必ず選ぶ属性の範囲の選択肢の 1 つ。
     *
     * @param value {@code attr_no}（0 は指定なし）
     * @param label 画面に出す名前（「0: 指定なし」「1: 年度」「2: 学校（年度 / 学校）」のように、その範囲に入る属性を並べる）
     */
    record RequiredLevel(int value, String label) {
    }

    /**
     * 権限レベルの説明の表の 1 行（できること 1 つと、レベル 1〜6 のそれぞれでできるか）。
     *
     * @param name  できること
     * @param marks レベル 1〜6 の順に、できるかの印（「○」「×」「変更」「参照」など）
     */
    record CapabilityRow(String name, List<String> marks) {
    }

    /**
     * 権限レベルの説明の表を作る。印は {@link Role#can(Permission)} から作る（レベルと操作の対応を、ここに書かない）。
     *
     * @return できることの行（画面の上から順）
     */
    static List<CapabilityRow> capabilities() {
        List<Role> levels = Arrays.stream(PermissionLevel.values())
                .map(Role::ofLevel).toList();
        return List.of(
                row("設定（属性・出席区分・役割）、ユーザーの管理、アクセスログ", levels,
                        r -> r.can(Permission.SETTINGS_MANAGE) ? "○" : "×"),
                row("講義・学生のデータの追加・変更・削除", levels,
                        r -> r.can(Permission.LECTURES_EDIT) ? "○" : "×"),
                row("担当以外の講義（出席・実施日と時限・履修者）", levels,
                        r -> r.can(Permission.ALL_LECTURES_EDIT) ? "変更" : r.can(Permission.ALL_LECTURES_VIEW) ? "参照" : "×"),
                row("担当の講義（出席・実施日と時限・履修者・出席の CSV）", levels,
                        r -> r.can(Permission.OWN_LECTURES_EDIT) ? "変更" : "参照"),
                row("見られる学生", levels, r -> r.can(Permission.ALL_STUDENTS_VIEW) ? "すべて" : "担当の講義の履修者"),
                row("時限出席率リストで数える講義", levels, r -> r.can(Permission.ALL_LECTURES_VIEW) ? "すべて" : "担当の講義"));
    }

    private static CapabilityRow row(String name, List<Role> levels, Function<Role, String> mark) {
        return new CapabilityRow(name, levels.stream().map(mark).toList());
    }

    /**
     * 立場の一覧と追加の欄を出す（{@code GET /settings/roles}）。
     *
     * @param user  ログインしている人（自分の立場は権限レベルを変えられないことを画面に出す）
     * @param model 画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws net.mayuzumi.ams.web.ForbiddenException 設定を扱えない立場のとき
     */
    @GetMapping
    String list(CurrentUser user, Model model) {
        user.require(Permission.SETTINGS_MANAGE);
        model.addAttribute("roles", roles.findAll(user.tenant()));
        model.addAttribute("ownRole", user.role().code());
        // 権限レベルの選択肢と、できることの説明の表
        model.addAttribute("permissionLevels", PermissionLevel.values());
        model.addAttribute("levelDefault", PermissionLevel.DEFAULT.value());
        model.addAttribute("capabilities", capabilities());
        model.addAttribute("studentLevels", levels(attributes.findDefinitions(user.tenant(), AttributeTarget.STUDENT)));
        model.addAttribute("lectureLevels", levels(attributes.findDefinitions(user.tenant(), AttributeTarget.LECTURE)));
        model.addAttribute("requiredDefault", REQUIRED_DEFAULT);
        // 「講義担当者を操作できる」をチェックしたときのダイアログ：この値より大きい権限レベル（担当以外の講義を変えられないレベル）で出す
        model.addAttribute("manageConfirmAbove", Role.maxLevel(Permission.ALL_LECTURES_EDIT));
        model.addAttribute("manageConfirm", INSTRUCTOR_MANAGE_CONFIRM);
        return "settings/roles";
    }

    /**
     * 属性の定義から、必ず選ぶ属性の範囲の選択肢を作る。
     *
     * @param definitions 属性の定義（学生か講義のもの。並びは問わない）
     * @return 「0: 指定なし」と、{@code attr_no} の順に、その属性までの範囲の選択肢
     */
    static List<RequiredLevel> levels(List<AttributeDefinition> definitions) {
        List<AttributeDefinition> sorted = definitions.stream()
                .sorted(Comparator.comparingInt(AttributeDefinition::attrNo)).toList();
        List<RequiredLevel> levels = new ArrayList<>();
        levels.add(new RequiredLevel(0, "0: 指定なし"));
        List<String> names = new ArrayList<>();
        for (AttributeDefinition d : sorted) {
            names.add(d.attrName());
            String label = names.size() == 1 ? d.attrNo() + ": " + d.attrName()
                    : d.attrNo() + ": " + d.attrName() + "（" + String.join(" / ", names) + "）";
            levels.add(new RequiredLevel(d.attrNo(), label));
        }
        return levels;
    }

    /**
     * 立場を追加する（{@code POST /settings/roles}）。
     *
     * @param user                             ログインしている人
     * @param roleCode                         立場コード（全角は半角にし、半角英数字と - _ で 20 文字以内）
     * @param roleName                         名前（{@value #NAME_MAX} 文字まで）
     * @param permissionLevel                  権限レベル（1〜6）
     * @param managesInstructors               講義担当者を操作できる（講義担当の追加・削除。見られる講義だけ）
     * @param assignableAsInstructor           講義を担当することができる
     * @param requiredAttrLevelStudentLists    学生別の出席率リスト（①②で共通）で必ず選ぶ属性の範囲（0〜{@value #REQUIRED_MAX}）
     * @param requiredAttrLevelLectureLists    講義別の出席率リスト（③④で共通）の同じ値
     * @param requiredAttrLevelBulkDownload    ファイル操作の出席の一括ダウンロード【講義ごと】の同じ値（講義の属性）
     * @param requiredAttrLevelBulkDownloadStudents ファイル操作の出席の一括ダウンロード【学生ごと】の同じ値（学生の属性）
     * @param displayOrder                     表示順（0〜{@value #ORDER_MAX}）
     * @param redirect                         結果のメッセージを渡す
     * @return 一覧へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 設定を扱えない立場のとき
     */
    @PostMapping
    String create(CurrentUser user, @RequestParam String roleCode, @RequestParam String roleName,
            @RequestParam(defaultValue = "") String permissionLevel,
            @RequestParam(defaultValue = "false") boolean managesInstructors,
            @RequestParam(defaultValue = "false") boolean assignableAsInstructor,
            @RequestParam(defaultValue = "0") String requiredAttrLevelStudentLists,
            @RequestParam(defaultValue = "0") String requiredAttrLevelLectureLists,
            @RequestParam(defaultValue = "0") String requiredAttrLevelBulkDownload,
            @RequestParam(defaultValue = "0") String requiredAttrLevelBulkDownloadStudents,
            @RequestParam String displayOrder, RedirectAttributes redirect) {
        // 権限を先に確かめる（入力の形が正しくないときも、権限のない人には 403 を返す）
        user.require(Permission.SETTINGS_MANAGE);
        int[] required = parseRequired(requiredAttrLevelStudentLists, requiredAttrLevelLectureLists,
                requiredAttrLevelBulkDownload, requiredAttrLevelBulkDownloadStudents);
        String code = FormText.code(roleCode);
        int level = parseLevel(permissionLevel);
        Optional<String> error = ROLE_CODE.matcher(code).matches()
                ? validate(roleName, level, required, displayOrder)
                : Optional.of("役割コードは半角英数字と - _ で 20 文字以内にしてください。");
        if (error.isEmpty()) {
            RoleRow role = new RoleRow(code, FormText.clean(roleName), level, managesInstructors,
                    assignableAsInstructor,
                    required[0], required[1], required[2], required[3], Integer.parseInt(displayOrder.strip()), 0, 0);
            if (!roles.insert(user.tenant(), role)) {
                error = Optional.of("役割コード " + code + " はすでにあります。");
            }
        }
        redirect.addFlashAttribute("message", error.orElse(code + " を追加しました。" + noLectureNote(level, assignableAsInstructor)
                + instructorManageNote(level, managesInstructors)));
        return "redirect:/settings/roles";
    }

    /**
     * 立場を変える（{@code POST /settings/roles/{立場コード}}）。引数は {@link #create} と同じ（立場コードは URL で、変えられない）。
     *
     * @param user                             ログインしている人（自分の立場の権限レベルは変えられない）
     * @param roleCode                         立場コード（URL）
     * @param roleName                         名前
     * @param permissionLevel                  権限レベル（1〜6）
     * @param managesInstructors               講義担当者を操作できる
     * @param assignableAsInstructor           講義を担当することができる（講義担当になっているユーザーがいれば外せない）
     * @param requiredAttrLevelStudentLists    学生別の出席率リスト（①②で共通）で必ず選ぶ属性の範囲
     * @param requiredAttrLevelLectureLists    講義別の出席率リスト（③④で共通）の同じ値
     * @param requiredAttrLevelBulkDownload    ファイル操作の出席の一括ダウンロード【講義ごと】の同じ値（講義の属性）
     * @param requiredAttrLevelBulkDownloadStudents ファイル操作の出席の一括ダウンロード【学生ごと】の同じ値（学生の属性）
     * @param displayOrder                     表示順
     * @param redirect                         結果のメッセージを渡す
     * @return 一覧へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 設定を扱えない立場のとき
     * @throws NotFoundException その立場がないとき
     */
    @PostMapping("/{roleCode}")
    String update(CurrentUser user, @PathVariable String roleCode, @RequestParam String roleName,
            @RequestParam(defaultValue = "") String permissionLevel,
            @RequestParam(defaultValue = "false") boolean managesInstructors,
            @RequestParam(defaultValue = "false") boolean assignableAsInstructor,
            @RequestParam(defaultValue = "0") String requiredAttrLevelStudentLists,
            @RequestParam(defaultValue = "0") String requiredAttrLevelLectureLists,
            @RequestParam(defaultValue = "0") String requiredAttrLevelBulkDownload,
            @RequestParam(defaultValue = "0") String requiredAttrLevelBulkDownloadStudents,
            @RequestParam String displayOrder, RedirectAttributes redirect) {
        // 権限を先に確かめる（入力の形が正しくないときも、権限のない人には 403 を返す）
        user.require(Permission.SETTINGS_MANAGE);
        int[] required = parseRequired(requiredAttrLevelStudentLists, requiredAttrLevelLectureLists,
                requiredAttrLevelBulkDownload, requiredAttrLevelBulkDownloadStudents);
        RoleRow current = roles.findByCode(user.tenant(), roleCode).orElseThrow(NotFoundException::new);
        int level = parseLevel(permissionLevel);
        Optional<String> error = validate(roleName, level, required, displayOrder);
        // 自分の立場かは、URL のコードではなく DB から読んだコードで比べる（大文字・小文字は区別しない。DB と同じ）
        if (error.isEmpty() && current.roleCode().equalsIgnoreCase(user.role().code())
                && level != PermissionLevel.ALL_MENUS.value()) {
            error = Optional.of("自分の役割の権限レベルは「1: " + PermissionLevel.ALL_MENUS.label() + "」から変えられません。");
        }
        if (error.isEmpty() && !assignableAsInstructor && current.instructors() > 0) {
            error = Optional.of(roleCode + " には講義担当になっているユーザーがいるため、「講義を担当することができる」は外せません。"
                    + "先に講義担当から削除してください。");
        }
        if (error.isEmpty()) {
            roles.update(user.tenant(), new RoleRow(current.roleCode(), FormText.clean(roleName), level,
                    managesInstructors, assignableAsInstructor, required[0], required[1], required[2], required[3],
                    Integer.parseInt(displayOrder.strip()), 0, 0));
        }
        redirect.addFlashAttribute("message",
                error.orElse(current.roleCode() + " を変更しました。" + noLectureNote(level, assignableAsInstructor)
                        + instructorManageNote(level, managesInstructors)));
        return "redirect:/settings/roles";
    }

    /**
     * 一覧のチェックボックスで選んだ立場を、まとめて削除する（{@code POST /settings/roles/selected/delete}）。
     *
     * <p>ユーザーがいる立場は削除せず、理由をメッセージに出す。
     *
     * @param user     ログインしている人
     * @param selected 選んだ立場コード（何も選ばなければ {@code null}）
     * @param redirect 結果のメッセージを渡す
     * @return 一覧へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 設定を扱えない立場のとき
     */
    @PostMapping("/selected/delete")
    String remove(CurrentUser user, @RequestParam(name = "roleCodes", required = false) List<String> selected,
            RedirectAttributes redirect) {
        user.require(Permission.SETTINGS_MANAGE);
        List<String> codes = BulkDelete.selected(selected);
        if (codes.isEmpty()) {
            redirect.addFlashAttribute("message", "削除する役割を選んでください。");
            return "redirect:/settings/roles";
        }
        BulkDelete result = new BulkDelete();
        for (String code : codes) {
            switch (roles.remove(user.tenant(), code)) {
                case REMOVED -> result.removed();
                case NOT_FOUND -> result.skip(code, "ありません。");
                case IN_USE -> result.skip(code, "ユーザーが使っているため、削除できませんでした。");
            }
        }
        redirect.addFlashAttribute("message", result.message(result.removedCount() + " 件の役割を削除しました。"));
        return "redirect:/settings/roles";
    }

    /** 指定する属性の範囲（学生別・講義別・一括ダウンロードの講義ごと・学生ごと）を数にする。数でなければ -1（validate で拒む） */
    private static int[] parseRequired(String... values) {
        int[] required = new int[values.length];
        for (int i = 0; i < values.length; i++) {
            try {
                required[i] = Integer.parseInt(values[i].strip());
            } catch (NumberFormatException e) {
                required[i] = -1;
            }
        }
        return required;
    }

    /** 権限レベルを数にする。数でなければ 0（validate で拒む） */
    private static int parseLevel(String value) {
        try {
            return Integer.parseInt(value.strip());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * 講義を担当することができない役割で、担当以外の講義も見られないとき（見られる講義がない）の注意。止めはしない。
     *
     * @param level                  権限レベル
     * @param assignableAsInstructor 講義を担当することができる
     * @return 注意の文（先頭に空白）。当てはまらなければ空の文字列
     */
    static String noLectureNote(int level, boolean assignableAsInstructor) {
        return !assignableAsInstructor && level > Role.maxLevel(Permission.ALL_LECTURES_VIEW)
                ? " この役割は講義を担当することができないため、見られる講義がありません。"
                : "";
    }

    /**
     * 担当以外の講義を変えられない役割（権限レベル 4〜6）に「講義担当者を操作できる」を付けたときの注意。止めはしない。
     *
     * <p>その役割の人は、見られる講義に自分やほかの人を講義担当として足せる。足された人は、その講義を担当の講義として扱えるので、
     * レベル 4 の人が自分を足すと、参照のみだった担当以外の講義でも出席などを変えられるようになる（利用者と決めて、止めずに注意だけを出す）。
     *
     * @param level              権限レベル
     * @param managesInstructors 講義担当者を操作できる
     * @return 注意の文（先頭に空白）。当てはまらなければ空の文字列
     */
    static String instructorManageNote(int level, boolean managesInstructors) {
        return managesInstructors && level > Role.maxLevel(Permission.ALL_LECTURES_EDIT)
                ? " この役割は「講義担当者を操作できる」があるため、" + INSTRUCTOR_MANAGE_RISK
                : "";
    }

    private static Optional<String> validate(String roleName, int level, int[] required, String displayOrder) {
        if (!FormText.required(FormText.clean(roleName), NAME_MAX)) {
            return Optional.of("役割の名前を入力してください（" + NAME_MAX + " 文字まで）。");
        }
        // t_user_roles の確認制約 chk_user_roles_level と同じ決まり
        if (PermissionLevel.of(level).isEmpty()) {
            return Optional.of("権限レベルは 1〜" + PermissionLevel.values().length + " で選んでください。");
        }
        // t_user_roles の確認制約 chk_user_roles_required と同じ決まり。属性の定義にない値も受け付ける（定義にない attr_no は飛ばす）
        for (int value : required) {
            if (value < 0 || value > REQUIRED_MAX) {
                return Optional.of("リストで指定する属性は 0〜" + REQUIRED_MAX + " で選んでください。");
            }
        }
        try {
            int order = Integer.parseInt(displayOrder.strip());
            if (order < 0 || order > ORDER_MAX) {
                return Optional.of("表示順は 0〜" + ORDER_MAX + " で入力してください。");
            }
        } catch (NumberFormatException e) {
            return Optional.of("表示順は 0〜" + ORDER_MAX + " で入力してください。");
        }
        return Optional.empty();
    }
}
