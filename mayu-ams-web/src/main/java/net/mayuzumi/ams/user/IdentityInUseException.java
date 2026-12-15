package net.mayuzumi.ams.user;

import org.springframework.dao.DuplicateKeyException;

import net.mayuzumi.ams.user.UserRepository.NewIdentity;

/**
 * CSV ファイルのユーザーをまとめて追加するときに、ID サービスのアカウントの値を DB が重複とみなした例外。
 *
 * <p>DB は照合の値を照合順序（{@code utf8mb4_unicode_ci}）で比べるので、大文字・小文字だけでなく、アクセントなどの違いも同じとみなす。
 * アプリのチェックでは別の値でも、DB では同じになることがあるので、どの行の値かを持って、画面にその行のエラーとして出す。
 * {@link DuplicateKeyException} なので、トランザクションは取り消される。
 */
class IdentityInUseException extends DuplicateKeyException {

    private static final long serialVersionUID = 1L;

    /** 追加できなかった行（{@link UserCsv.Entry}）。 */
    private final transient UserCsv.Entry entry;

    /** 追加できなかったアカウント。 */
    private final transient NewIdentity identity;

    /**
     * オブジェクトの生成（{@link UserRepository} が呼び出す）。
     *
     * @param entry    追加できなかった行
     * @param identity 追加できなかったアカウント
     */
    IdentityInUseException(UserCsv.Entry entry, NewIdentity identity) {
        super("アカウントを使っている人がいる：" + identity.idpCode());
        this.entry = entry;
        this.identity = identity;
    }

    /**
     * 追加できなかった行を返す。
     *
     * @return 追加できなかった行
     */
    UserCsv.Entry entry() {
        return entry;
    }

    /**
     * 追加できなかったアカウントを返す。
     *
     * @return 追加できなかったアカウント
     */
    NewIdentity identity() {
        return identity;
    }
}
