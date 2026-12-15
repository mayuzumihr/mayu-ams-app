/**
 * 出席管理システム（mayu-ams-app）の Web アプリ。
 *
 * <p>学校の出席を管理するマルチテナントの Web アプリ（最初のテナントは日本工学院）。Spring Boot・Thymeleaf・Spring JDBC の
 * {@code JdbcClient} で作り、DB は MySQL 8.4。起動クラスは {@link net.mayuzumi.ams.AmsApplication}。
 *
 * <p>いちばん大事な決まりは、テナントの分離。すべての表の主キー・外部キーの先頭は {@code tenant_code} で、
 * リポジトリは必ず {@link net.mayuzumi.ams.tenant.TenantJdbc} を通して、SQL に {@code :tenant} を入れる。
 * テナントはログインからだけ決まり、画面の入力からは決めない。他のテナントのコードや、見る権限のないデータは 404 にする。
 *
 * <p>パッケージは、機能ごとに分ける。
 * <ul>
 * <li>{@code tenant}：ログイン、テナント、立場、DB の唯一の入口</li>
 * <li>{@code attribute}：属性（{@code attr_01}〜{@code attr_10}）と属性の木、その設定の画面</li>
 * <li>{@code lecture}：講義、講義担当、履修者、実施日・時限</li>
 * <li>{@code attendance}：出席の入力・保存、出席の一覧（講義・学生）、出席の CSV ファイル</li>
 * <li>{@code student}：学生と年度ごとの属性</li>
 * <li>{@code report}：出席率リスト ①〜④</li>
 * <li>{@code bulk}：ファイル操作（出席の一括アップロードの入口・一括ダウンロード）</li>
 * <li>{@code csvjob}：時間のかかる CSV の処理に共通の部品（同じ人は同時に 1 つ、同時にする数、進み具合）</li>
 * <li>{@code user}：ユーザーの管理</li>
 * <li>{@code status}：出席区分の設定</li>
 * <li>{@code role}：立場の設定</li>
 * <li>{@code home}：トップ画面</li>
 * <li>{@code web}：画面に共通の部品（例外、入力の文字、CSV、一覧の戻り先など）</li>
 * <li>{@code config}：開発用の起動の設定</li>
 * </ul>
 */
package net.mayuzumi.ams;
