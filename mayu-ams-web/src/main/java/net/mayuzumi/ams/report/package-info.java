/**
 * 出席率リスト ①〜④（上部メニュー「リスト作成」、{@code /lists}）。
 *
 * <p>① 学生別 / 講義全体、② 学生別 / 講義ごと、③ 講義別 / 学生全体、④ 講義別 / 学生ごと（{@link net.mayuzumi.ams.report.RateList}）。
 * 出席率は、出席として数える時限の合計 ÷ 出席すべき時限の合計で、区分は {@code t_attendance_statuses} のフラグで決める。
 * 出席の行がない時限は未入力として数える。一般教員は、担当の講義の分だけを数える。
 *
 * <p>条件の属性と期間は、「属性を記憶する」「期間を記憶する」にチェックを入れると cookie に覚え、メニューから開き直したときに欄に入れる
 * （{@link net.mayuzumi.ams.web.RememberedConditions}。4 つのリストで 1 つの cookie。属性・期間・チェックの状態は、学生系〈①②〉と講義系〈③④〉で分けて覚える）。
 *
 * <p>CSV は、同じ人のものを同時に 1 つだけ作り（{@link net.mayuzumi.ams.report.RateRepository#forEachAlone}）、
 * このインスタンスで同時に作る数と区切りの大きさは、作っている CSV の進み具合から自動で決める。
 * 作っているあいだは、画面のダイアログと進み具合・キャンセル・画面が開いているかをやりとりする。
 * これらの部品は、ファイル操作の一括の処理と共通で、{@code csvjob} パッケージにある（2026-12-02 に移した。
 * {@link net.mayuzumi.ams.csvjob.CsvUserLock}・{@link net.mayuzumi.ams.csvjob.CsvLimiter}・{@link net.mayuzumi.ams.csvjob.CsvWatch}）。
 */
package net.mayuzumi.ams.report;
