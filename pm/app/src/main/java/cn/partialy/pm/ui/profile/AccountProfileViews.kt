package cn.partialy.pm.ui.profile

import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivityAccountProfileRefreshedBinding
import cn.partialy.pm.databinding.ItemAccountProfileEditRowBinding
import kotlin.math.ceil

internal class AccountProfileViews(val root: ViewGroup) {
    val statusBarSpacer = view<View>(R.id.accountProfileStatusBarSpacer)
    val scroll = view<NestedScrollView>(R.id.accountProfileScrollView)
    val back = view<View>(R.id.accountProfileBackButton)
    val avatar = view<ImageView>(R.id.accountProfileAvatar)
    val avatarAction = view<View>(R.id.accountProfileAvatarChip)
    val usernameRow = view<View>(R.id.accountProfileUsernameRow)
    val username = view<TextView>(R.id.accountProfileUsernameValue)
    val loginNameRow = view<View>(R.id.accountProfileLoginNameRow)
    val loginName = view<TextView>(R.id.accountProfileLoginNameValue)
    val emailRow = view<View>(R.id.accountProfileEmailRow)
    val email = view<TextView>(R.id.accountProfileEmailValue)
    val phoneRow = view<View>(R.id.accountProfilePhoneRow)
    val phone = view<TextView>(R.id.accountProfilePhoneValue)
    val idRow = view<View>(R.id.accountProfileIdRow)
    val userId = view<TextView>(R.id.accountProfileIdValue)
    val createdAt = view<TextView>(R.id.accountProfileCreatedAtValue)
    val lastLogin = view<TextView>(R.id.accountProfileLastLoginValue)
    val loveCount = view<TextView>(R.id.accountProfileLoveCountValue)
    val collectedCount = view<TextView>(R.id.accountProfileCollectedPlaylistsValue)
    val localCount = view<TextView>(R.id.accountProfileLocalPlaylistsValue)
    val save = view<View>(R.id.accountProfileSaveButton)
    val logout = view<View>(R.id.accountProfileLogoutButton)

    val genderRow = root.findViewById<View>(R.id.accountProfileGenderRow)
        ?: view(R.id.accountProfileGender)
    val gender = root.findViewById<TextView>(R.id.accountProfileGenderValue)
        ?: classicRow(genderRow, R.string.account_profile_label_gender).profileEditValue
    val birthdayRow = root.findViewById<View>(R.id.accountProfileBirthdayRow)
        ?: view(R.id.accountProfileBirthday)
    val birthday = root.findViewById<TextView>(R.id.accountProfileBirthdayValue)
        ?: classicRow(birthdayRow, R.string.account_profile_label_birthday).profileEditValue
    val passwordRow = root.findViewById<View>(R.id.accountProfilePasswordRow)
        ?: classicRow(view(R.id.accountProfilePassword), R.string.account_profile_change_password).root
    val classicBio = root.findViewById<View>(R.id.accountProfileBio)?.let {
        classicRow(it, R.string.account_profile_label_bio)
    }

    private fun classicRow(row: View, label: Int) =
        ItemAccountProfileEditRowBinding.bind(row).apply { profileEditLabel.setText(label) }

    private fun <T : View> view(id: Int): T = checkNotNull(root.findViewById<T>(id))
}

internal class RefreshedAccountProfileView(val binding: ActivityAccountProfileRefreshedBinding) {
    private val density = binding.root.resources.displayMetrics.density
    private var bottomInset = 0

    init {
        binding.profileHeaderGlass.bindBackdropSource(binding.profileBackdrop)
        binding.profileTopChrome.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateHeader()
        }
        binding.profileHeroNameRow.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateHeader()
        }
        binding.accountProfileScrollView.setOnScrollChangeListener(
            NestedScrollView.OnScrollChangeListener { _, _, _, _, _ -> updateHeader() },
        )
        binding.profileHeaderIdentity.setOnClickListener {
            binding.accountProfileScrollView.smoothScrollTo(0, 0)
        }
    }

    fun applyAppearance() {
        binding.profileHeaderGlass.applyAppearanceFromPrefs()
        updateHeader()
    }

    fun applyBottomInset(inset: Int) {
        bottomInset = inset
        updateHeader()
    }

    fun renderName(username: String) {
        binding.profileHeroName.text = username
        binding.profileHeroNameRow.contentDescription = "$username，" +
            binding.root.context.getString(R.string.account_profile_edit_username_title)
        binding.profileHeaderName.text = username
        binding.profileHeaderIdentity.contentDescription =
            binding.root.context.getString(R.string.account_profile_back_to_top, username)
    }

    fun renderDraft(
        nicknameChanged: Boolean,
        loginNameChanged: Boolean,
        genderChanged: Boolean,
        birthdayChanged: Boolean,
        bioChanged: Boolean,
        saving: Boolean,
        busy: Boolean,
    ) {
        val dirtyCount = listOf(nicknameChanged, loginNameChanged, genderChanged, birthdayChanged, bioChanged).count { it }
        markChanged(binding.profileUsernameLabel, nicknameChanged)
        markChanged(binding.profileLoginNameLabel, loginNameChanged)
        markChanged(binding.profileGenderLabel, genderChanged)
        markChanged(binding.profileBirthdayLabel, birthdayChanged)
        markChanged(binding.profileBioLabel, bioChanged)
        val saveLabel = if (saving) R.string.account_profile_saving else R.string.account_profile_save_short
        binding.profileSaveLabel.setText(saveLabel)
        binding.accountProfileSaveButton.contentDescription = binding.root.context.getString(saveLabel)
        binding.accountProfileSaveButton.isInvisible = dirtyCount == 0 && !saving
        binding.accountProfileSaveButton.isEnabled = dirtyCount > 0 && !busy
        binding.profileDraftBanner.isVisible = dirtyCount > 0
        binding.profileDiscard.isEnabled = !saving
        binding.profileDraftMessage.text =
            binding.root.context.getString(R.string.account_profile_unsaved_count, dirtyCount)
        binding.profileBioInput.isEnabled = !saving
        binding.profileHeaderGlass.notifyBackdropChanged()
    }

    private fun markChanged(label: TextView, changed: Boolean) {
        label.setCompoundDrawablesRelativeWithIntrinsicBounds(
            0, 0, if (changed) R.drawable.bg_account_profile_draft_dot else 0, 0,
        )
    }

    private fun updateHeader() {
        val chromeHeight = binding.profileTopChrome.height
        if (chromeHeight == 0) return
        val scroll = binding.accountProfileScrollView
        if (scroll.paddingTop != chromeHeight || scroll.paddingBottom != bottomInset) {
            scroll.updatePadding(top = chromeHeight, bottom = bottomInset)
        }
        val glass = binding.profileHeaderGlass
        val glassHeight = chromeHeight + ceil(glass.effectiveFeatherHeightPx).toInt()
        if (glass.layoutParams.height != glassHeight) glass.updateLayoutParams { height = glassHeight }
        glass.activeSolidHeightPx = chromeHeight.toFloat()
        val trigger = maxOf(96f * density, binding.profileHeroNameRow.bottom + 6f * density)
        val progress = (scroll.scrollY / trigger).coerceIn(0f, 1f)
        glass.glassProgress = progress
        if (progress > 0f) glass.notifyBackdropChanged()

        val identityProgress = ((progress - 0.90f) / 0.10f).coerceIn(0f, 1f)
        binding.profileHeaderTitle.apply {
            isInvisible = identityProgress == 1f
            alpha = 1f - identityProgress
            translationY = -6f * density * identityProgress
        }
        binding.profileHeaderIdentity.apply {
            isInvisible = identityProgress == 0f
            isEnabled = progress >= 0.96f
            alpha = identityProgress
            translationY = 6f * density * (1f - identityProgress)
        }
    }
}
