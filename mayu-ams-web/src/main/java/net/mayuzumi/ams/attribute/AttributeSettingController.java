package net.mayuzumi.ams.attribute;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import net.mayuzumi.ams.attribute.AttributeSettingRepository.DefinitionRow;
import net.mayuzumi.ams.attribute.AttributeSettingRepository.Result;
import net.mayuzumi.ams.attribute.AttributeSettingRepository.ValueRow;
import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.tenant.Permission;
import net.mayuzumi.ams.web.BulkDelete;
import net.mayuzumi.ams.web.FormText;
import net.mayuzumi.ams.web.NotFoundException;

/**
 * 属性の設定の画面（{@code /settings/attributes}）。属性の定義・選択肢と、属性の木（{@code /settings/attributes/tree}）を扱う。
 *
 * <p>扱えるのは、設定を扱える立場（{@link Permission#SETTINGS_MANAGE}。システム管理者）だけで、ほかは 403。
 * 講義・学生のデータや属性の木で使っているものは、削除や意味の変更をしない（{@link AttributeSettingRepository}）。
 * 選択肢コードは半角英数字だけ（"-" を木の経路の区切りに使うため。"_" も使わない決まり）。
 * 結果のメッセージは、リダイレクトのあとの画面の上に出す（フラッシュの {@code message}）。
 */
@Controller
@RequestMapping("/settings/attributes")
class AttributeSettingController {

    /** 対象の種類と名前（{@link AttributeTarget} の順、画面の表と選択肢に使う）。 */
    private static final Map<String, String> TARGETS = Collections.unmodifiableMap(
            Arrays.stream(AttributeTarget.values()).collect(Collectors.toMap(AttributeTarget::code,
                    AttributeTarget::label, (a, b) -> a, LinkedHashMap::new)));

    // 選択肢コードは英数字だけ（ノードコードの区切りの "-" と、"_" は使えない。例：NEEC の年度 FY2026）
    private static final Pattern VALUE_CODE = Pattern.compile("[A-Za-z0-9]{1,30}");
    private static final int ATTR_NAME_MAX = 50;
    private static final int VALUE_NAME_MAX = 100;
    private static final int NODE_CODE_MAX = 100;
    private static final int DEFINITION_ORDER_MAX = 255;
    private static final int VALUE_ORDER_MAX = 65535;

    private final AttributeSettingRepository settings;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param settings 属性の設定のリポジトリ
     */
    AttributeSettingController(AttributeSettingRepository settings) {
        this.settings = settings;
    }

    /**
     * 属性の定義と選択肢の画面を出す（{@code GET /settings/attributes}）。
     *
     * <p>選択肢の属性番号ごとに、それを使う属性の名前（例：3 → 「講義：学校、学生：学校」）も出す。
     *
     * @param user  ログインしている人
     * @param model 画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws net.mayuzumi.ams.web.ForbiddenException 設定を扱えない立場のとき
     */
    @GetMapping
    String attributes(CurrentUser user, Model model) {
        user.require(Permission.SETTINGS_MANAGE);
        List<DefinitionRow> definitions = settings.findDefinitions(user.tenant());
        // 選択肢の属性番号 → それを使う属性の名前（例：3 → 「講義：学校、学生：学校」）
        Map<Integer, String> usedBy = definitions.stream()
                .collect(Collectors.groupingBy(DefinitionRow::valueSetNo, Collectors.mapping(
                        d -> TARGETS.get(d.targetType()) + "：" + d.attrName(), Collectors.joining("、"))));
        model.addAttribute("targets", TARGETS);
        model.addAttribute("definitions", definitions);
        model.addAttribute("values", settings.findValues(user.tenant()));
        model.addAttribute("usedBy", usedBy);
        return "settings/attributes";
    }

    // ---- 属性の定義

    /**
     * 属性の定義を追加する（{@code POST /settings/attributes/definitions}）。
     *
     * @param user     ログインしている人
     * @param targetType   対象の種類（{@link AttributeTarget#code()}）
     * @param attrNo       属性番号（1〜10）
     * @param attrName     名前（{@value #ATTR_NAME_MAX} 文字まで）
     * @param displayOrder 表示順（0〜{@value #DEFINITION_ORDER_MAX}）
     * @param valueSetNo   選択肢の属性番号（1〜10。同じ対象の別の属性と重ねない）
     * @param redirect 結果のメッセージを渡す
     * @return 属性の画面へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 設定を扱えない立場のとき
     * @throws net.mayuzumi.ams.web.NotFoundException 対象の種類が正しくないとき
     */
    @PostMapping("/definitions")
    String createDefinition(CurrentUser user, @RequestParam String targetType, @RequestParam String attrNo,
            @RequestParam String attrName, @RequestParam String displayOrder, @RequestParam String valueSetNo,
            RedirectAttributes redirect) {
        user.require(Permission.SETTINGS_MANAGE);
        requireTarget(targetType);
        Integer no = parse(attrNo, 1, 10);
        Optional<String> error = no == null
                ? Optional.of("属性番号は 1〜10 で選んでください。")
                : validateDefinition(attrName, displayOrder, valueSetNo);
        if (error.isEmpty()) {
            DefinitionRow definition = new DefinitionRow(targetType, no, FormText.clean(attrName),
                    parse(displayOrder, 0, DEFINITION_ORDER_MAX), parse(valueSetNo, 1, 10), 0);
            error = switch (settings.insertDefinition(user.tenant(), definition)) {
                case DONE -> Optional.empty();
                case DUPLICATE -> Optional.of(TARGETS.get(targetType) + "の属性 " + no + " はすでにあります。");
                case VALUES_TAKEN -> Optional.of(valuesTaken(definition));
                case NOT_FOUND, IN_USE -> throw new IllegalStateException();
            };
        }
        redirect.addFlashAttribute("message", error.orElse("属性を追加しました。"));
        return "redirect:/settings/attributes";
    }

    /**
     * 属性の定義を変える（{@code POST /settings/attributes/definitions/{対象}/{属性番号}}）。
     *
     * <p>データがある属性は、選択肢の属性番号を変えられない（値の意味が変わるため）。
     *
     * @param user     ログインしている人
     * @param targetType   対象の種類（URL）
     * @param attrNo       属性番号（URL）
     * @param attrName     名前
     * @param displayOrder 表示順
     * @param valueSetNo   選択肢の属性番号
     * @param redirect 結果のメッセージを渡す
     * @return 属性の画面へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 設定を扱えない立場のとき
     * @throws net.mayuzumi.ams.web.NotFoundException 対象の種類・属性番号が正しくないとき、その定義がないとき
     */
    @PostMapping("/definitions/{targetType}/{attrNo}")
    String updateDefinition(CurrentUser user, @PathVariable String targetType, @PathVariable int attrNo,
            @RequestParam String attrName, @RequestParam String displayOrder, @RequestParam String valueSetNo,
            RedirectAttributes redirect) {
        user.require(Permission.SETTINGS_MANAGE);
        requireTarget(targetType);
        requireAttrNo(attrNo);
        Optional<String> error = validateDefinition(attrName, displayOrder, valueSetNo);
        if (error.isEmpty()) {
            DefinitionRow definition = new DefinitionRow(targetType, attrNo, FormText.clean(attrName),
                    parse(displayOrder, 0, DEFINITION_ORDER_MAX), parse(valueSetNo, 1, 10), 0);
            error = switch (settings.updateDefinition(user.tenant(), definition)) {
                case DONE -> Optional.empty();
                case NOT_FOUND -> throw new NotFoundException();
                case DUPLICATE, IN_USE -> Optional.of("データがある属性は、選択肢の属性番号を変えられません。");
                case VALUES_TAKEN -> Optional.of(valuesTaken(definition));
            };
        }
        redirect.addFlashAttribute("message", error.orElse("属性を変更しました。"));
        return "redirect:/settings/attributes";
    }

    /**
     * 一覧のチェックボックスで選んだ属性を、まとめて削除する（{@code POST /settings/attributes/definitions/selected/delete}）。
     *
     * <p>データがある属性は削除せず、理由をメッセージに出す。形の正しくない値（画面からは来ない）は飛ばす。
     *
     * @param user     ログインしている人
     * @param selected 選んだ属性（「対象:属性番号」の形。例：LECTURE:5。何も選ばなければ {@code null}）
     * @param redirect 結果のメッセージを渡す
     * @return 属性の画面へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 設定を扱えない立場のとき
     */
    @PostMapping("/definitions/selected/delete")
    String removeDefinitions(CurrentUser user,
            @RequestParam(name = "definitions", required = false) List<String> selected, RedirectAttributes redirect) {
        user.require(Permission.SETTINGS_MANAGE);
        List<String> values = BulkDelete.selected(selected);
        if (values.isEmpty()) {
            redirect.addFlashAttribute("message", "削除する属性を選んでください。");
            return "redirect:/settings/attributes";
        }
        BulkDelete result = new BulkDelete();
        for (String value : values) {
            String[] parts = value.split(":", -1);
            Optional<AttributeTarget> target = parts.length == 2 ? AttributeTarget.fromCode(parts[0]) : Optional.empty();
            int attrNo;
            try {
                attrNo = target.isPresent() ? Integer.parseInt(parts[1]) : 0;
            } catch (NumberFormatException e) {
                attrNo = 0;
            }
            if (attrNo < 1 || attrNo > 10) {
                // 画面からは来ない形なので、何もしない
                continue;
            }
            String label = target.get().label() + "の属性 " + attrNo;
            switch (settings.removeDefinition(user.tenant(), target.get().code(), attrNo)) {
                case DONE -> result.removed();
                case NOT_FOUND -> result.skip(label, "ありません。");
                case DUPLICATE, IN_USE, VALUES_TAKEN -> result.skip(label, "データがあるため、削除できませんでした。");
            }
        }
        redirect.addFlashAttribute("message", result.message(result.removedCount() + " 件の属性を削除しました。"));
        return "redirect:/settings/attributes";
    }

    // ---- 属性の選択肢

    /**
     * 選択肢を追加する（{@code POST /settings/attributes/values}）。
     *
     * @param user     ログインしている人
     * @param valueCode    選択肢コード（全角は半角にし、半角英数字だけで 30 文字以内。テナントの中で一意）
     * @param valueSetNo   選択肢の属性番号（1〜10）
     * @param valueName    名前（{@value #VALUE_NAME_MAX} 文字まで）
     * @param displayOrder 表示順（0〜{@value #VALUE_ORDER_MAX}）
     * @param redirect 結果のメッセージを渡す
     * @return 属性の画面の選択肢の欄へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 設定を扱えない立場のとき
     */
    @PostMapping("/values")
    String createValue(CurrentUser user, @RequestParam String valueCode, @RequestParam String valueSetNo,
            @RequestParam String valueName, @RequestParam String displayOrder, RedirectAttributes redirect) {
        user.require(Permission.SETTINGS_MANAGE);
        String code = FormText.code(valueCode);
        Integer no = parse(valueSetNo, 1, 10);
        Optional<String> error;
        if (!VALUE_CODE.matcher(code).matches()) {
            error = Optional.of("選択肢コードは半角英数字で 30 文字以内にしてください（- や _ は使えません）。");
        } else if (no == null) {
            error = Optional.of("選択肢の属性番号は 1〜10 で選んでください。");
        } else {
            error = validateValue(valueName, displayOrder);
        }
        if (error.isEmpty()) {
            ValueRow value = new ValueRow(code, no, FormText.clean(valueName),
                    parse(displayOrder, 0, VALUE_ORDER_MAX), 0);
            if (settings.insertValue(user.tenant(), value) == Result.DUPLICATE) {
                error = Optional.of("選択肢コード " + code + " はすでにあります（コードはテナントの中で一意）。");
            }
        }
        redirect.addFlashAttribute("message", error.orElse(code + " を追加しました。"));
        return "redirect:/settings/attributes#values";
    }

    /**
     * 選択肢の名前と表示順を変える（{@code POST /settings/attributes/values/{選択肢コード}}）。
     *
     * @param user     ログインしている人
     * @param valueCode    選択肢コード（URL。変えられない）
     * @param valueName    名前
     * @param displayOrder 表示順
     * @param redirect 結果のメッセージを渡す
     * @return 属性の画面の選択肢の欄へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 設定を扱えない立場のとき
     * @throws net.mayuzumi.ams.web.NotFoundException その選択肢がないとき
     */
    @PostMapping("/values/{valueCode}")
    String updateValue(CurrentUser user, @PathVariable String valueCode, @RequestParam String valueName,
            @RequestParam String displayOrder, RedirectAttributes redirect) {
        user.require(Permission.SETTINGS_MANAGE);
        Optional<String> error = validateValue(valueName, displayOrder);
        if (error.isEmpty()) {
            ValueRow value = new ValueRow(valueCode, 0, FormText.clean(valueName),
                    parse(displayOrder, 0, VALUE_ORDER_MAX), 0);
            if (settings.updateValue(user.tenant(), value) == Result.NOT_FOUND) {
                throw new NotFoundException();
            }
        }
        redirect.addFlashAttribute("message", error.orElse(valueCode + " を変更しました。"));
        return "redirect:/settings/attributes#values";
    }

    /**
     * 一覧のチェックボックスで選んだ選択肢を、まとめて削除する（{@code POST /settings/attributes/values/selected/delete}）。
     *
     * <p>講義・学生のデータか属性の木で使っている選択肢は削除せず、理由をメッセージに出す。
     *
     * @param user     ログインしている人
     * @param selected 選んだ選択肢コード（何も選ばなければ {@code null}）
     * @param redirect 結果のメッセージを渡す
     * @return 属性の画面の選択肢の欄へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 設定を扱えない立場のとき
     */
    @PostMapping("/values/selected/delete")
    String removeValues(CurrentUser user, @RequestParam(name = "valueCodes", required = false) List<String> selected,
            RedirectAttributes redirect) {
        user.require(Permission.SETTINGS_MANAGE);
        List<String> codes = BulkDelete.selected(selected);
        if (codes.isEmpty()) {
            redirect.addFlashAttribute("message", "削除する選択肢を選んでください。");
            return "redirect:/settings/attributes#values";
        }
        BulkDelete result = new BulkDelete();
        for (String code : codes) {
            switch (settings.removeValue(user.tenant(), code)) {
                case DONE -> result.removed();
                case NOT_FOUND -> result.skip(code, "ありません。");
                case DUPLICATE, IN_USE, VALUES_TAKEN ->
                    result.skip(code, "講義・学生のデータか属性の木で使っているため、削除できませんでした。");
            }
        }
        redirect.addFlashAttribute("message", result.message(result.removedCount() + " 件の選択肢を削除しました。"));
        return "redirect:/settings/attributes#values";
    }

    // ---- 属性の木

    /**
     * 属性の木の画面を出す（{@code GET /settings/attributes/tree}）。
     *
     * <p>ノードの一覧（使用数つき）と、講義・学生の属性の組み合わせのうち木にないもの（ノードを足すか、データを直す）を出す。
     *
     * @param user  ログインしている人
     * @param model 画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws net.mayuzumi.ams.web.ForbiddenException 設定を扱えない立場のとき
     */
    @GetMapping("/tree")
    String tree(CurrentUser user, Model model) {
        user.require(Permission.SETTINGS_MANAGE);
        model.addAttribute("nodes", settings.findNodes(user.tenant()));
        model.addAttribute("values", settings.findValues(user.tenant()));
        // 講義・学生の属性の組み合わせのうち、木にないもの（ノードを足すか、データを直す）
        model.addAttribute("outside", settings.pathsOutsideTree(user.tenant()));
        return "settings/attribute-tree";
    }

    /**
     * 属性の木にノードを追加する（{@code POST /settings/attributes/tree}）。
     *
     * @param user     ログインしている人
     * @param parentNodeCode 親のノードコード（空なら最上位）
     * @param valueCode      選択肢コード
     * @param displayOrder   表示順（0〜{@value #VALUE_ORDER_MAX}）
     * @param redirect 結果のメッセージを渡す
     * @return 木の画面へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 設定を扱えない立場のとき
     */
    @PostMapping("/tree")
    String createNode(CurrentUser user, @RequestParam(required = false) String parentNodeCode,
            @RequestParam String valueCode, @RequestParam String displayOrder, RedirectAttributes redirect) {
        user.require(Permission.SETTINGS_MANAGE);
        String parent = FormText.clean(parentNodeCode);
        String value = valueCode.strip();
        Integer order = parse(displayOrder, 0, VALUE_ORDER_MAX);
        String nodeCode = parent == null ? value : parent + "-" + value;
        String message;
        if (order == null) {
            message = "表示順は 0〜" + VALUE_ORDER_MAX + " で入力してください。";
        } else if (nodeCode.length() > NODE_CODE_MAX) {
            message = "木が深すぎます（ノードコードは " + NODE_CODE_MAX + " 文字まで）。";
        } else {
            message = switch (settings.insertNode(user.tenant(), parent, value, order)) {
                case DONE -> nodeCode + " を追加しました。";
                case NOT_FOUND -> "親のノードか選択肢がありません。";
                case DUPLICATE, IN_USE, VALUES_TAKEN -> nodeCode + " はすでにあります。";
            };
        }
        redirect.addFlashAttribute("message", message);
        return "redirect:/settings/attributes/tree";
    }

    /**
     * ノードの表示順を変える（{@code POST /settings/attributes/tree/{ノードコード}}）。
     *
     * @param user     ログインしている人
     * @param nodeCode     ノードコード（URL）
     * @param displayOrder 表示順
     * @param redirect 結果のメッセージを渡す
     * @return 木の画面へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 設定を扱えない立場のとき
     * @throws net.mayuzumi.ams.web.NotFoundException そのノードがないとき
     */
    @PostMapping("/tree/{nodeCode}")
    String updateNode(CurrentUser user, @PathVariable String nodeCode, @RequestParam String displayOrder,
            RedirectAttributes redirect) {
        user.require(Permission.SETTINGS_MANAGE);
        Integer order = parse(displayOrder, 0, VALUE_ORDER_MAX);
        String message;
        if (order == null) {
            message = "表示順は 0〜" + VALUE_ORDER_MAX + " で入力してください。";
        } else if (settings.updateNode(user.tenant(), nodeCode, order) == Result.NOT_FOUND) {
            throw new NotFoundException();
        } else {
            message = nodeCode + " の表示順を変更しました。";
        }
        redirect.addFlashAttribute("message", message);
        return "redirect:/settings/attributes/tree";
    }

    /**
     * 一覧のチェックボックスで選んだノードを、まとめて削除する（{@code POST /settings/attributes/tree/selected/delete}）。
     *
     * <p>深いノードから削除する（親と子をいっしょに選んだときも、子を消してから親を消せるように）。
     * 下にノードがあるもの、講義・学生のデータが経路を使っているものは削除せず、理由をメッセージに出す。
     *
     * @param user     ログインしている人
     * @param selected 選んだノードコード（何も選ばなければ {@code null}）
     * @param redirect 結果のメッセージを渡す
     * @return 木の画面へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 設定を扱えない立場のとき
     */
    @PostMapping("/tree/selected/delete")
    String removeNodes(CurrentUser user, @RequestParam(name = "nodeCodes", required = false) List<String> selected,
            RedirectAttributes redirect) {
        user.require(Permission.SETTINGS_MANAGE);
        List<String> codes = new ArrayList<>(BulkDelete.selected(selected));
        if (codes.isEmpty()) {
            redirect.addFlashAttribute("message", "削除するノードを選んでください。");
            return "redirect:/settings/attributes/tree";
        }
        codes.sort(Comparator.comparingLong((String c) -> c.chars().filter(ch -> ch == '-').count()).reversed());
        BulkDelete result = new BulkDelete();
        for (String code : codes) {
            switch (settings.removeNode(user.tenant(), code)) {
                case REMOVED -> result.removed();
                case NOT_FOUND -> result.skip(code, "ありません。");
                case HAS_CHILDREN ->
                    result.skip(code, "下にノードがあるため、削除できませんでした。先に下のノードを削除してください。");
                case USED -> result.skip(code,
                        "講義・学生のデータがこの組み合わせを使っているため、削除できませんでした。先にデータの属性を変えてください。");
            }
        }
        redirect.addFlashAttribute("message", result.message(result.removedCount() + " 件のノードを削除しました。"));
        return "redirect:/settings/attributes/tree";
    }

    private static void requireTarget(String targetType) {
        if (AttributeTarget.fromCode(targetType).isEmpty()) {
            throw new NotFoundException();
        }
    }

    private static void requireAttrNo(int attrNo) {
        if (attrNo < 1 || attrNo > 10) {
            throw new NotFoundException();
        }
    }

    private static String valuesTaken(DefinitionRow definition) {
        return TARGETS.get(definition.targetType()) + "の別の属性が、選択肢の属性番号 " + definition.valueSetNo()
                + " を使っています（同じ対象の属性どうしで、同じ番号は使えません）。";
    }

    private static Optional<String> validateDefinition(String attrName, String displayOrder, String valueSetNo) {
        if (!FormText.required(FormText.clean(attrName), ATTR_NAME_MAX)) {
            return Optional.of("属性名を入力してください（" + ATTR_NAME_MAX + " 文字まで）。");
        }
        if (parse(displayOrder, 0, DEFINITION_ORDER_MAX) == null) {
            return Optional.of("表示順は 0〜" + DEFINITION_ORDER_MAX + " で入力してください。");
        }
        if (parse(valueSetNo, 1, 10) == null) {
            return Optional.of("選択肢の属性番号は 1〜10 で選んでください。");
        }
        return Optional.empty();
    }

    private static Optional<String> validateValue(String valueName, String displayOrder) {
        if (!FormText.required(FormText.clean(valueName), VALUE_NAME_MAX)) {
            return Optional.of("選択肢名を入力してください（" + VALUE_NAME_MAX + " 文字まで）。");
        }
        if (parse(displayOrder, 0, VALUE_ORDER_MAX) == null) {
            return Optional.of("表示順は 0〜" + VALUE_ORDER_MAX + " で入力してください。");
        }
        return Optional.empty();
    }

    // min〜max の整数。数字でないか、範囲の外なら null
    private static Integer parse(String value, int min, int max) {
        try {
            int number = Integer.parseInt(value.strip());
            return number >= min && number <= max ? number : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
