package net.mayuzumi.ams.accesslog;

/**
 * アクセスログの種類（{@code t_access_logs.event_type}）。
 */
enum AccessEventType {

    /** ログインした（ID サービスでも、デモのボタンでも）。 */
    LOGIN("ログイン"),

    /** 画面を見た（GET）。 */
    VIEW("閲覧"),

    /** フォームを送った（POST など。登録・変更・削除・アップロード）。 */
    CHANGE("変更");

    private final String label;

    AccessEventType(String label) {
        this.label = label;
    }

    /**
     * 画面に出す名前を返す。
     *
     * @return 名前（ログイン・閲覧・変更）
     */
    String label() {
        return label;
    }

    /**
     * 画面の値から種類を決める。
     *
     * @param value 種類の名前（LOGIN など。大文字・小文字は区別しない）
     * @return 種類。空か、どれでもなければ {@code null}（絞らない）
     */
    static AccessEventType parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        for (AccessEventType type : values()) {
            if (type.name().equalsIgnoreCase(value.strip())) {
                return type;
            }
        }
        return null;
    }
}
