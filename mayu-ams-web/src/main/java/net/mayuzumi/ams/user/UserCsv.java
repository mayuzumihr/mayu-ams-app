package net.mayuzumi.ams.user;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;
import org.springframework.ui.Model;

import net.mayuzumi.ams.tenant.Role;
import net.mayuzumi.ams.tenant.RoleDirectory;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.user.UserRepository.IdentityValue;
import net.mayuzumi.ams.user.UserRepository.IdpItem;
import net.mayuzumi.ams.user.UserRepository.NewIdentity;
import net.mayuzumi.ams.web.CodeStart;
import net.mayuzumi.ams.web.CsvUpload;
import net.mayuzumi.ams.web.CsvUploadLimits;
import net.mayuzumi.ams.web.DataCsv;
import net.mayuzumi.ams.web.FormText;
import net.mayuzumi.ams.web.ReservedCodes;

/**
 * ユーザーの CSV ファイルのアップロード（列・テンプレートファイル・チェック）。流れは {@link CsvUpload}。
 *
 * <p>列は ユーザー ID・役割・姓・名・姓のフリガナ・名のフリガナ・略称・メールアドレスと、テナントの ID サービス（{@code t_tenant_idps}）ごとの
 * ログインに使うアカウント（見出しは登録の 2 ページ目の欄の名前と同じ）。
 * メールアドレスで照合する ID サービスの欄が空なら、登録の画面の初期値と同じく、メールアドレスを使う。
 * 「役割」の列（画面と CSV の見出しの「役割」は、このコメントの「立場」と同じもの）は立場のコード（{@code t_user_roles.role_code}）で書き、大文字・小文字の違いは登録されている形に直す。
 *
 * <p>すでにあるユーザー ID、ほかの人が使っているアカウントの値、ファイルの中の重複（大文字・小文字だけの違いも）はエラーにする（上書きしない）。
 */
@Component
class UserCsv implements DataCsv<UserCsv.Entry> {

    // メールアドレスの列は 8 列目、ID サービスのアカウントの列は 9 列目から
    private static final int EMAIL_COLUMN = 7;
    private static final int FIRST_IDENTITY = 8;
    private static final List<String> SAMPLE_GIVEN_NAMES = List.of("太郎", "花子", "次郎");
    private static final List<String> SAMPLE_GIVEN_NAMES_KANA = List.of("タロウ", "ハナコ", "ジロウ");

    /**
     * 登録する 1 件（チェックしたあとの値）。
     *
     * @param lineNo     ファイルの行番号（エラーの「3 行目：…」に使う）
     * @param user       ユーザー
     * @param identities いっしょに登録する ID サービスのアカウント（空の欄の ID サービスは入れない）
     */
    record Entry(int lineNo, UserRow user, List<NewIdentity> identities) {
    }

    private final UserRepository users;
    private final RoleDirectory roles;
    private final CsvUploadLimits limits;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param users  ユーザーのリポジトリ
     * @param roles  テナントの立場を読む部品
     * @param limits アップロードの上限
     */
    UserCsv(UserRepository users, RoleDirectory roles, CsvUploadLimits limits) {
        this.users = users;
        this.roles = roles;
        this.limits = limits;
    }

    @Override
    public String subject() {
        return "ユーザー";
    }

    @Override
    public String listPath() {
        return "/users";
    }

    @Override
    public String fileName() {
        return "users";
    }

    @Override
    public CsvUploadLimits.Limit limit() {
        return limits.users();
    }

    /**
     * チェックした行を、1 つのトランザクションで登録する。アカウントの値を DB だけが同じとみなしたときは、どの行かをエラーで返す（{@link #inUseError}）。
     *
     * @param tenant ログインしている人のテナント
     * @param rows   登録する行
     * @return 画面に出すエラー。登録できたら空
     */
    @Override
    public Optional<String> insertAll(TenantContext tenant, List<Entry> rows) {
        try {
            users.insertAll(tenant, rows);
        } catch (IdentityInUseException e) {
            return Optional.of(inUseError(tenant, e));
        }
        return Optional.empty();
    }

    /**
     * CSV の列を作る（ID サービスの列は、テナントの ID サービスから作る）。
     *
     * @param tenant ログインしている人のテナント
     * @return CSV の列
     */
    @Override
    public List<CsvUpload.Column> columns(TenantContext tenant) {
        return columns(users.findIdps(tenant));
    }

    private static List<CsvUpload.Column> columns(List<IdpItem> idps) {
        String name = UserController.NAME_MAX + " 文字まで";
        List<CsvUpload.Column> columns = new ArrayList<>(List.of(
                new CsvUpload.Column("ユーザーID", true, "半角英数字と . _ - で 30 文字以内"),
                new CsvUpload.Column("役割", true, "役割のコード（下の一覧）"),
                new CsvUpload.Column("姓", true, name),
                new CsvUpload.Column("名", true, name),
                new CsvUpload.Column("姓のフリガナ", false, UserController.KANA_MAX + " 文字まで"),
                new CsvUpload.Column("名のフリガナ", false, UserController.KANA_MAX + " 文字まで"),
                new CsvUpload.Column("略称", false, UserController.SHORT_NAME_MAX + " 文字まで"),
                new CsvUpload.Column("メールアドレス", false, UserController.EMAIL_MAX + " 文字まで")));
        for (IdpItem idp : idps) {
            String note;
            if (!idp.matchesByClaim()) {
                note = "アカウント ID（" + UserController.SUBJECT_MAX + " 文字まで。大文字・小文字を区別する）。空なら登録しない";
            } else if (UserController.EMAIL_CLAIM.equalsIgnoreCase(idp.matchClaim())) {
                note = "照合の値（" + UserController.MATCH_VALUE_MAX + " 文字まで）。空ならメールアドレスを使う（メールアドレスも空なら登録しない）";
            } else {
                note = "照合の値（" + UserController.MATCH_VALUE_MAX + " 文字まで）。空なら登録しない";
            }
            columns.add(new CsvUpload.Column(label(idp), false, note));
        }
        return columns;
    }

    /**
     * 登録のときに、アカウントの値を DB が重複とみなした行のエラーを作る。
     *
     * <p>ファイルの中の重複とほかのユーザーの値はチェックで止めるので、ここに来るのは、DB だけが同じとみなす値
     * （アクセントなどの違い）か、チェックのあとでほかの人が同じ値を登録したとき。
     *
     * @param tenant ログインしている人のテナント
     * @param e      {@link UserRepository#insertAll} が投げた例外
     * @return 「3 行目：…」の形のエラー
     */
    private String inUseError(TenantContext tenant, IdentityInUseException e) {
        NewIdentity identity = e.identity();
        String value = identity.matchValue() != null ? identity.matchValue() : identity.idpSubject();
        String name = users.findIdps(tenant).stream()
                .filter(idp -> idp.idpCode().equalsIgnoreCase(identity.idpCode()))
                .findFirst()
                .map(UserCsv::label)
                .orElse(identity.idpCode());
        return CsvUpload.lineError(e.entry().lineNo(), name + "「" + value + "」は、ファイルのほかの行か、ほかのユーザーの値と"
                + "同じとみなされるため、登録できませんでした（大文字・小文字やアクセントなどの違いは、同じとみなします）。"
                + "1 件も登録していません。");
    }

    // 登録の 2 ページ目の欄の名前と同じ
    private static String label(IdpItem idp) {
        return idp.matchesByClaim()
                ? "証明情報（IdP: " + idp.idpName() + " / Claim Type: " + idp.matchClaim() + "）"
                : "証明情報（IdP: " + idp.idpName() + " / Subject）";
    }

    /**
     * アップロードの画面（手順 1：ファイルの選択）を出す。立場のコードの一覧も出す。
     *
     * @param tenant ログインしている人のテナント
     * @param errors 前の送信のエラー（はじめて開いたときは空）
     * @param model  画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     */
    @Override
    public String showForm(TenantContext tenant, List<String> errors, Model model) {
        List<CsvUpload.Choices> choices = List.of(new CsvUpload.Choices("役割", roles.findAll(tenant).stream()
                .map(r -> new CsvUpload.Choice(r.code(), r.label()))
                .toList()));
        return CsvUpload.showForm(model, subject(), listPath(), columns(users.findIdps(tenant)),
                List.of("ID サービスのアカウントを登録しなかったユーザーは、ログインできません。あとから詳細の画面で登録できます。"),
                choices, errors, limits, limit());
    }

    /**
     * テンプレートファイルの見本の 3 行を作る。
     *
     * <p>立場は表示順の最後のもの（ふつうはいちばんできることが少ない立場。登録の画面の初期値と同じ）。
     * 1 行目だけ、メールアドレスで照合する ID サービスの欄に値を書く（2・3 行目は空なので、メールアドレスを使うことを見せる）。
     *
     * @param tenant ログインしている人のテナント
     * @return 見本の行
     */
    @Override
    public List<List<String>> samples(TenantContext tenant) {
        List<Role> choices = roles.findAll(tenant);
        String role = choices.isEmpty() ? "" : choices.getLast().code();
        List<IdpItem> idps = users.findIdps(tenant);
        List<List<String>> samples = new ArrayList<>();
        for (int i = 0; i < SAMPLE_GIVEN_NAMES.size(); i++) {
            String userId = "sample.user" + (i + 1);
            String email = userId + "@example.com";
            List<String> sample = new ArrayList<>(List.of(userId, role, "サンプル", SAMPLE_GIVEN_NAMES.get(i),
                    "サンプル", SAMPLE_GIVEN_NAMES_KANA.get(i), "サンプル " + SAMPLE_GIVEN_NAMES.get(i), email));
            // 1 行目だけ、メールアドレスで照合する ID サービスの欄に値を書く（2・3 行目は空なので、メールアドレスを使う）
            for (IdpItem idp : idps) {
                sample.add(i == 0 && byEmail(idp) ? email : "");
            }
            samples.add(sample);
        }
        return samples;
    }

    /**
     * ユーザーデータのダウンロードの行を作る（テンプレートファイルと同じ列）。
     *
     * <p>ユーザー ID・役割のコード・姓・名・フリガナ・略称・メールアドレスと、ID サービスごとのアカウント
     * （照合の値で結び付ける ID サービスは照合の値、ほかはアカウント ID。なければ空）。
     *
     * @param tenant ログインしている人のテナント
     * @param rows   ユーザー（一覧と同じ条件で読んだもの）
     * @return CSV のデータの行
     */
    List<List<String>> records(TenantContext tenant, List<UserRow> rows) {
        List<IdpItem> idps = users.findIdps(tenant);
        // ユーザー ID（小文字）→ ID サービスのコード（小文字）→ アカウント
        Map<String, Map<String, IdentityValue>> identities = new HashMap<>();
        for (IdentityValue identity : users.findAllIdentities(tenant)) {
            identities.computeIfAbsent(identity.userId().toLowerCase(Locale.ROOT), k -> new HashMap<>())
                    .put(identity.idpCode().toLowerCase(Locale.ROOT), identity);
        }
        List<List<String>> records = new ArrayList<>();
        for (UserRow row : rows) {
            List<String> record = new ArrayList<>(List.of(row.userId(), row.role().code(), nonNull(row.familyName()),
                    nonNull(row.givenName()), nonNull(row.familyNameKana()), nonNull(row.givenNameKana()),
                    nonNull(row.shortName()), nonNull(row.email())));
            Map<String, IdentityValue> own = identities.getOrDefault(row.userId().toLowerCase(Locale.ROOT), Map.of());
            for (IdpItem idp : idps) {
                IdentityValue identity = own.get(idp.idpCode().toLowerCase(Locale.ROOT));
                record.add(identity == null ? ""
                        : nonNull(idp.matchesByClaim() ? identity.matchValue() : identity.idpSubject()));
            }
            records.add(record);
        }
        return records;
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }

    private static boolean byEmail(IdpItem idp) {
        return idp.matchesByClaim() && UserController.EMAIL_CLAIM.equalsIgnoreCase(idp.matchClaim());
    }

    /**
     * ファイルの文字を読み、すべての行をチェックする（DB は読むだけ）。
     *
     * <p>確認の画面の「次へ」と、「登録」でもう一度チェックするときに使う。
     *
     * @param tenant ログインしている人のテナント
     * @param text   ファイルの文字
     * @return チェックの結果（エラーが 1 つでもあれば、登録しない）
     */
    @Override
    public CsvUpload.Checked<Entry> check(TenantContext tenant, String text) {
        List<IdpItem> idps = users.findIdps(tenant);
        List<CsvUpload.Column> columns = columns(idps);
        CsvUpload.Read read = CsvUpload.read(text, columns.stream().map(CsvUpload.Column::name).toList(),
                limits.users().maxRows());
        if (!read.errors().isEmpty()) {
            return new CsvUpload.Checked<>(List.of(), List.of(), read.errors());
        }
        List<Role> roleChoices = roles.findAll(tenant);
        Set<String> existingIds = users.existingUserIds(tenant, read.rows().stream()
                .map(row -> CsvUpload.code(row.get(0)))
                .filter(id -> UserController.USER_ID.matcher(id).matches())
                .toList());
        // ID サービスごとの、行のアカウントの値（行の順。空なら null）と、すでにほかの人が使っている値
        Map<String, List<String>> identityValues = new LinkedHashMap<>();
        Map<String, Set<String>> usedValues = new HashMap<>();
        for (IdpItem idp : idps) {
            int column = FIRST_IDENTITY + idps.indexOf(idp);
            List<String> values = new ArrayList<>();
            for (CsvUpload.Row row : read.rows()) {
                values.add(identityValue(idp, row.get(column), email(row)));
            }
            identityValues.put(idp.idpCode(), values);
            usedValues.put(idp.idpCode(), users.existingIdentityValues(tenant, idp.idpCode(), idp.matchesByClaim(),
                    values.stream().filter(v -> v != null).distinct().toList()));
        }

        Map<String, Integer> seenIds = new HashMap<>();
        Map<String, Map<String, Integer>> seenValues = new HashMap<>();
        List<Entry> entries = new ArrayList<>();
        List<List<String>> preview = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (int r = 0; r < read.rows().size(); r++) {
            CsvUpload.Row row = read.rows().get(r);
            int before = errors.size();
            String userId = CsvUpload.code(row.get(0));
            String key = userId.toLowerCase(Locale.ROOT);
            if (!UserController.USER_ID.matcher(userId).matches()) {
                errors.add(CsvUpload.lineError(row.lineNo(), "ユーザー ID「" + userId
                        + "」は、半角英数字と . _ - で 30 文字以内で書いてください。"));
            } else if (seenIds.containsKey(key)) {
                errors.add(CsvUpload.lineError(row.lineNo(), "ユーザー ID「" + userId + "」は、" + seenIds.get(key)
                        + " 行目と同じです。"));
            } else if (CodeStart.isSymbol(userId)) {
                errors.add(CsvUpload.lineError(row.lineNo(), CodeStart.message("ユーザー ID", userId)));
            } else if (ReservedCodes.contains(userId)) {
                errors.add(CsvUpload.lineError(row.lineNo(), ReservedCodes.message("ユーザー ID", userId)));
            } else if (existingIds.contains(key)) {
                errors.add(CsvUpload.lineError(row.lineNo(), "ユーザー ID「" + userId + "」は、すでに登録されています。"));
            }
            seenIds.putIfAbsent(key, row.lineNo());

            String roleCode = CsvUpload.code(row.get(1));
            Optional<Role> role = roleChoices.stream().filter(c -> c.code().equalsIgnoreCase(roleCode)).findFirst();
            UserRow user = new UserRow(userId, role.orElse(null), FormText.clean(row.get(2)),
                    FormText.clean(row.get(3)), FormText.clean(row.get(4)), FormText.clean(row.get(5)),
                    FormText.clean(row.get(6)), email(row), null);
            if (role.isEmpty()) {
                errors.add(CsvUpload.lineError(row.lineNo(), roleCode.isEmpty() ? "役割のコードを書いてください。"
                        : "役割「" + roleCode + "」は、登録されている役割のコードにありません。"));
            } else {
                UserController.validate(user).ifPresent(e -> errors.add(CsvUpload.lineError(row.lineNo(), e)));
            }

            List<NewIdentity> identities = new ArrayList<>();
            List<String> shownIdentities = new ArrayList<>();
            for (IdpItem idp : idps) {
                String value = identityValues.get(idp.idpCode()).get(r);
                shownIdentities.add(value == null ? "" : value);
                if (value == null) {
                    continue;
                }
                // 照合の値は大文字・小文字を区別しない（DB の照合順序）。アカウント ID は区別する（utf8mb4_bin）
                String valueKey = idp.matchesByClaim() ? value.toLowerCase(Locale.ROOT) : value;
                Map<String, Integer> seen = seenValues.computeIfAbsent(idp.idpCode(), k -> new HashMap<>());
                int max = idp.matchesByClaim() ? UserController.MATCH_VALUE_MAX : UserController.SUBJECT_MAX;
                if (value.length() > max) {
                    errors.add(CsvUpload.lineError(row.lineNo(), label(idp) + "は " + max + " 文字までです。"));
                } else if (FormText.hasControl(value)) {
                    errors.add(CsvUpload.lineError(row.lineNo(), FormText.controlMessage(label(idp))));
                } else if (seen.containsKey(valueKey)) {
                    errors.add(CsvUpload.lineError(row.lineNo(), label(idp) + "「" + value + "」は、"
                            + seen.get(valueKey) + " 行目と同じです。"));
                } else if (usedValues.get(idp.idpCode()).contains(valueKey)) {
                    errors.add(CsvUpload.lineError(row.lineNo(), label(idp) + "「" + value
                            + "」は、ほかのユーザーが使っています。"));
                }
                seen.putIfAbsent(valueKey, row.lineNo());
                identities.add(new NewIdentity(idp.idpCode(), idp.matchesByClaim() ? value : null,
                        idp.matchesByClaim() ? null : value));
            }

            if (errors.size() == before) {
                entries.add(new Entry(row.lineNo(), user, identities));
                List<String> shown = new ArrayList<>(List.of(String.valueOf(row.lineNo()), userId,
                        user.role().label(), user.familyName(), user.givenName(), orEmpty(user.familyNameKana()),
                        orEmpty(user.givenNameKana()), orEmpty(user.shortName()), orEmpty(user.email())));
                shown.addAll(shownIdentities);
                preview.add(shown);
            }
        }
        return errors.isEmpty() ? new CsvUpload.Checked<>(entries, preview, List.of())
                : new CsvUpload.Checked<>(List.of(), List.of(), errors);
    }

    // メールアドレスの欄（全角の英数字・記号は半角にする）。空なら null
    private static String email(CsvUpload.Row row) {
        return FormText.clean(CsvUpload.code(row.get(EMAIL_COLUMN)));
    }

    // ID サービスのアカウントの値。照合の値は全角を半角にし、アカウント ID は前後の空白だけを除く。
    // メールアドレスで照合する ID サービスで空なら、メールアドレス。どちらもなければ null
    private static String identityValue(IdpItem idp, String raw, String email) {
        String value = FormText.clean(idp.matchesByClaim() ? CsvUpload.code(raw) : raw);
        return value == null && byEmail(idp) ? email : value;
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }
}
