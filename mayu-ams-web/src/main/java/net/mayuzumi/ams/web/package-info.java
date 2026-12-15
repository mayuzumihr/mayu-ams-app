/**
 * 画面に共通の部品。
 *
 * <p>例外（見つからないときの {@link net.mayuzumi.ams.web.NotFoundException}〈404〉、立場として許されないときの
 * {@link net.mayuzumi.ams.web.ForbiddenException}〈403〉）、入力の文字の処理（{@link net.mayuzumi.ams.web.FormText}・
 * {@link net.mayuzumi.ams.web.SearchKeyword}）、コードのルール（{@link net.mayuzumi.ams.web.CodeStart}・
 * {@link net.mayuzumi.ams.web.ReservedCodes}）、CSV の読み書きとアップロード（{@link net.mayuzumi.ams.web.Csv}・
 * {@link net.mayuzumi.ams.web.CsvUpload}）、一覧の戻り先（{@link net.mayuzumi.ams.web.ListReturn}）、
 * 一覧・リストのページ分けと 1 ページの行数（{@link net.mayuzumi.ams.web.Paging}）、
 * 一覧・リストの条件の記憶（{@link net.mayuzumi.ams.web.RememberedConditions}。属性・期間をブラウザーの cookie に覚える）、
 * まとめての削除（{@link net.mayuzumi.ams.web.BulkDelete}）、ブラウザー向けのセキュリティのヘッダー
 * （{@link net.mayuzumi.ams.web.SecurityHeaders}。CSP など）。テナントのデータは持たない。
 */
package net.mayuzumi.ams.web;
