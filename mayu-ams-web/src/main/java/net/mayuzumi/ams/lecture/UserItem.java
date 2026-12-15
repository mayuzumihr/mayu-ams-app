package net.mayuzumi.ams.lecture;

/**
 * 画面に表示するユーザー（講義担当と、その候補）。
 *
 * @param userId      ユーザー ID
 * @param displayName 画面に出す名前（略称。なければ姓）
 */
public record UserItem(String userId, String displayName) {
}
