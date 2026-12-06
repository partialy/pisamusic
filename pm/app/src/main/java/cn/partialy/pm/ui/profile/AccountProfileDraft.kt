package cn.partialy.pm.ui.profile

import android.os.Bundle
import cn.partialy.pm.model.AccountUser

internal data class AccountProfileDraft(
    val username: String = "",
    val gender: String? = null,
    val birthday: String? = null,
    val bio: String? = null,
) {
    constructor(user: AccountUser) : this(user.username, user.gender, user.birthday, user.bio)

    val normalizedBio: String? get() = bio?.trim()?.ifEmpty { null }

    fun rebase(previous: AccountProfileDraft, current: AccountProfileDraft) = AccountProfileDraft(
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
        putString("username", username)
        putString("gender", gender)
        putString("birthday", birthday)
        putString("bio", bio)
    }

    companion object {
        fun fromBundle(bundle: Bundle?) = AccountProfileDraft(
            username = bundle?.getString("username").orEmpty(),
            gender = bundle?.getString("gender"),
            birthday = bundle?.getString("birthday"),
            bio = bundle?.getString("bio"),
        )
    }
}
