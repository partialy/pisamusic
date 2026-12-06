package cn.partialy.pm.ui.profile

import android.os.Bundle
import cn.partialy.pm.model.AccountUser

internal data class AccountProfileDraft(
    val nickname: String = "",
    val username: String = "",
    val gender: String? = null,
    val birthday: String? = null,
    val bio: String? = null,
) {
    constructor(user: AccountUser) : this(
        nickname = user.displayName,
        username = user.username,
        gender = user.gender,
        birthday = user.birthday,
        bio = user.bio,
    )

    val normalizedBio: String? get() = bio?.trim()?.ifEmpty { null }

    fun rebase(previous: AccountProfileDraft, current: AccountProfileDraft) = AccountProfileDraft(
        nickname = if (nickname == previous.nickname) current.nickname else nickname,
        username = if (username == previous.username) current.username else username,
        gender = if (gender == previous.gender) current.gender else gender,
        birthday = if (birthday == previous.birthday) current.birthday else birthday,
        bio = if (bio == previous.bio) current.bio else bio,
    )

    fun changesFrom(saved: AccountProfileDraft): Map<String, String?> = buildMap {
        if (gender != saved.gender) put("gender", gender)
        if (birthday != saved.birthday) put("birthday", birthday)
        if (normalizedBio != saved.normalizedBio) put("bio", normalizedBio)
    }

    fun toBundle() = Bundle().apply {
        putString("nickname", nickname)
        putString("username", username)
        putString("gender", gender)
        putString("birthday", birthday)
        putString("bio", bio)
    }

    companion object {
        fun fromBundle(bundle: Bundle?) = AccountProfileDraft(
            nickname = bundle?.getString("nickname").orEmpty(),
            username = bundle?.getString("username").orEmpty(),
            gender = bundle?.getString("gender"),
            birthday = bundle?.getString("birthday"),
            bio = bundle?.getString("bio"),
        )
    }
}
