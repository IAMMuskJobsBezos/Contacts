package org.fossify.contacts.activities

import android.animation.LayoutTransition
import android.animation.ValueAnimator
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract.CommonDataKinds
import android.provider.ContactsContract.CommonDataKinds.Note
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import android.provider.ContactsContract.CommonDataKinds.Website
import android.provider.MediaStore
import android.telephony.PhoneNumberUtils
import android.text.InputFilter
import android.text.InputType
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.PathInterpolator
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.request.RequestOptions
import org.fossify.commons.dialogs.RadioGroupDialog
import org.fossify.commons.extensions.areSystemAnimationsEnabled
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.checkAppSideloading
import org.fossify.commons.extensions.getCachePhoto
import org.fossify.commons.extensions.getContactUriRawId
import org.fossify.commons.extensions.getContrastColor
import org.fossify.commons.extensions.getEmptyContact
import org.fossify.commons.extensions.getLookupUriRawId
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.getVisibleContactSources
import org.fossify.commons.extensions.hasContactPermissions
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.extensions.insetsController
import org.fossify.commons.extensions.normalizePhoneNumber
import org.fossify.commons.extensions.showErrorToast
import org.fossify.commons.extensions.toast
import org.fossify.commons.extensions.value
import org.fossify.commons.extensions.viewBinding
import org.fossify.commons.helpers.CONTACT_ID
import org.fossify.commons.helpers.ContactsHelper
import org.fossify.commons.helpers.DEFAULT_ADDRESS_TYPE
import org.fossify.commons.helpers.DEFAULT_EMAIL_TYPE
import org.fossify.commons.helpers.DEFAULT_EVENT_TYPE
import org.fossify.commons.helpers.DEFAULT_PHONE_NUMBER_TYPE
import org.fossify.commons.helpers.IS_PRIVATE
import org.fossify.commons.helpers.PERMISSION_READ_CONTACTS
import org.fossify.commons.helpers.PERMISSION_WRITE_CONTACTS
import org.fossify.commons.helpers.PHOTO_ADDED
import org.fossify.commons.helpers.PHOTO_CHANGED
import org.fossify.commons.helpers.PHOTO_REMOVED
import org.fossify.commons.helpers.PHOTO_UNCHANGED
import org.fossify.commons.helpers.SMT_PRIVATE
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.models.PhoneNumber
import org.fossify.commons.models.RadioItem
import org.fossify.commons.models.contacts.Address
import org.fossify.commons.models.contacts.Contact
import org.fossify.commons.models.contacts.Email
import org.fossify.commons.models.contacts.Event
import org.fossify.commons.models.contacts.Organization
import org.fossify.contacts.R
import org.fossify.contacts.databinding.ActivityEditContactBinding
import org.fossify.contacts.databinding.ViewEbFieldBinding
import org.fossify.contacts.extensions.config
import org.fossify.contacts.extensions.getCachePhotoUri
import org.fossify.contacts.extensions.keepTypedLineClearOfKeyboard
import org.fossify.contacts.extensions.setupInvertingOutlineButton
import org.fossify.contacts.extensions.setupInvertingPillButton
import org.fossify.contacts.extensions.showEbToast
import org.fossify.contacts.extensions.viewContact
import org.fossify.contacts.helpers.ADD_NEW_CONTACT_NUMBER
import org.fossify.contacts.helpers.IS_FROM_SIMPLE_CONTACTS
import org.fossify.contacts.helpers.KEY_EMAIL
import org.fossify.contacts.helpers.KEY_NAME
import java.util.LinkedList
import java.util.Locale

class EditContactActivity : ContactActivity() {
    companion object {
        private const val INTENT_TAKE_PHOTO = 1
        private const val INTENT_CHOOSE_PHOTO = 2
        private const val INTENT_CROP_PHOTO = 3

        private const val TAKE_PHOTO = 1
        private const val CHOOSE_PHOTO = 2
        private const val REMOVE_PHOTO = 3

        private const val OPTIONAL_FIELDS_EXPANDED = "optional_fields_expanded"

        private const val NAME_MAX_LENGTH = 20

        // a field's caps label fades and slides in as the field gains content
        private const val LABEL_ANIM_DURATION_MS = 220L
        private const val LABEL_ANIM_OFFSET_DP = 5f

        // Notes starts one line high and grows a line at a time to this many, then scrolls
        private const val NOTES_MAX_LINES = 5
        private const val NOTES_LINE_SPACING_MULTIPLIER = 1.4f
        private const val NOTES_GROW_DURATION_MS = 160L

        // lifts the pinned toggle above the fields sliding under it
        private const val PINNED_TOGGLE_ELEVATION_DP = 4f

        private const val TYPE_NAME = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        private const val TYPE_EMAIL = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        private const val TYPE_STREET = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        private const val TYPE_PARAGRAPH = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES

        // focus-to-compose
        private const val COMPOSE_DURATION_MS = 520L

        // opacity clears before the height finishes, so the block is invisible while the last
        // of the collapse plays out
        private const val COMPOSE_FADE_FRACTION = 0.8f

        // blur then focus is what moving between two fields looks like; without this grace
        // period the header would flicker collapsed -> expanded -> collapsed on every hop
        private const val COMPOSE_BLUR_GRACE_MS = 130L

        // CSS `ease`
        private val COMPOSE_EASING = PathInterpolator(0.25f, 0.1f, 0.25f, 1f)
    }

    private var lastPhotoIntentUri: Uri? = null
    private var isSaving = false
    private var isThirdPartyIntent = false
    private var originalContactSource = ""
    private var optionalFieldsExpanded = false
    private val binding by viewBinding(ActivityEditContactBinding::inflate)

    // the single flag the whole focus-to-compose transition is derived from
    private var isComposing = false
    private var composeAnimator: ValueAnimator? = null
    private var composeProgress = 0f
    private var identityBlockHeight = 0
    private val collapseRunnable = Runnable { setComposing(false) }

    private val density get() = resources.displayMetrics.density

    // every field group on the screen, in display order
    private val requiredFields get() = listOf(binding.contactFirstName, binding.contactSurname, binding.contactNumber)

    private val optionalFields
        get() = listOf(
            binding.contactEmail, binding.contactAddressLine1, binding.contactCity,
            binding.contactState, binding.contactZip, binding.contactNotes
        )

    private val allFields get() = requiredFields + optionalFields

    enum class PrimaryNumberStatus {
        UNCHANGED, STARRED, UNSTARRED
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)

        if (checkAppSideloading()) {
            return
        }

        optionalFieldsExpanded = savedInstanceState?.getBoolean(OPTIONAL_FIELDS_EXPANDED) ?: false

        setupEdgeToEdge(
            padTopSystem = listOf(binding.contactsHeader.root),
            padBottomImeAndSystem = listOf(binding.contactScrollview)
        )
        setupContactsHeader(binding.contactsHeader)
        setupButtons()

        val action = intent.action
        isThirdPartyIntent = action == Intent.ACTION_EDIT || action == Intent.ACTION_INSERT || action == ADD_NEW_CONTACT_NUMBER
        val isFromSimpleContacts = intent.getBooleanExtra(IS_FROM_SIMPLE_CONTACTS, false)
        if (isThirdPartyIntent && !isFromSimpleContacts) {
            handlePermission(PERMISSION_READ_CONTACTS) {
                if (it) {
                    handlePermission(PERMISSION_WRITE_CONTACTS) {
                        if (it) {
                            initContact()
                        } else {
                            toast(org.fossify.commons.R.string.no_contacts_permission)
                            hideKeyboard()
                            finish()
                        }
                    }
                } else {
                    toast(org.fossify.commons.R.string.no_contacts_permission)
                    hideKeyboard()
                    finish()
                }
            }
        } else {
            initContact()
        }
    }

    override fun onResume() {
        super.onResume()
        // the base class assumes the old full-bleed photo header and forces light status bar icons
        window.insetsController().isAppearanceLightStatusBars = getProperBackgroundColor().getContrastColor() != Color.WHITE
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(OPTIONAL_FIELDS_EXPANDED, optionalFieldsExpanded)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, resultData: Intent?) {
        super.onActivityResult(requestCode, resultCode, resultData)
        if (resultCode == RESULT_OK) {
            when (requestCode) {
                INTENT_TAKE_PHOTO, INTENT_CHOOSE_PHOTO -> startCropPhotoIntent(lastPhotoIntentUri, resultData?.data)
                INTENT_CROP_PHOTO -> loadAvatar(lastPhotoIntentUri.toString())
            }
        }
    }

    private fun setupButtons() {
        val accent = resources.getColor(R.color.eb_accent, theme)
        val onAccent = resources.getColor(R.color.eb_canvas, theme)
        val buttonRadius = resources.getDimension(R.dimen.eb_button_radius) / density

        // Cancel rests as a plum outline and fills on press; Save is the exact inverse. Both
        // carry a 2dp border so the two buttons measure identically.
        setupInvertingOutlineButton(
            button = binding.contactCancelButton,
            icon = binding.contactCancelIcon,
            label = binding.contactCancelLabel,
            outlineColor = accent,
            contrastColor = onAccent,
            cornerRadiusDp = buttonRadius
        )
        setupInvertingPillButton(
            button = binding.contactSaveButton,
            icon = binding.contactSaveIcon,
            label = binding.contactSaveLabel,
            fillColor = accent,
            contrastColor = onAccent,
            cornerRadiusDp = buttonRadius
        )

        binding.contactSaveButton.setOnClickListener { saveContact() }
        binding.contactCancelButton.setOnClickListener {
            hideKeyboard()
            finish()
        }

        // the toggle keeps no press state at all - colours and background come straight from the
        // layout, unlike the Cancel/Save/911 pills above it
        binding.contactOptionalToggle.setOnClickListener {
            setOptionalFieldsExpanded(!optionalFieldsExpanded)
        }

        binding.contactScrollview.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            updateOptionalTogglePinning(scrollY)
        }
    }

    // CSS `position: sticky; top: 0` on the toggle: it scrolls with the list until it reaches
    // the top of the scroll viewport, holds there, and settles back into the list on the way
    // down. The wrapper stays transparent, so fields keep scrolling visibly behind the pill.
    private fun updateOptionalTogglePinning(scrollY: Int) {
        val wrapper = binding.contactOptionalToggleWrapper
        val overshoot = scrollY - wrapper.top

        if (overshoot > 0) {
            wrapper.translationY = overshoot.toFloat()
            wrapper.translationZ = PINNED_TOGGLE_ELEVATION_DP * density
        } else {
            wrapper.translationY = 0f
            wrapper.translationZ = 0f
        }
    }

    private fun setOptionalFieldsExpanded(expanded: Boolean) {
        optionalFieldsExpanded = expanded
        binding.contactOptionalHolder.beVisibleIf(expanded)
        binding.contactOptionalLabel.setText(if (expanded) R.string.hide_optional_fields else R.string.show_optional_fields)
        binding.contactOptionalArrow.setImageResource(
            if (expanded) R.drawable.eb_ic_chevron_up else R.drawable.eb_ic_chevron_down
        )
    }

    private fun initContact() {
        var contactId = intent.getIntExtra(CONTACT_ID, 0)
        val action = intent.action
        if (contactId == 0 && (action == Intent.ACTION_EDIT || action == ADD_NEW_CONTACT_NUMBER)) {
            val data = intent.data
            if (data != null && data.path != null) {
                val rawId = if (data.path!!.contains("lookup")) {
                    if (data.pathSegments.last().startsWith("local_")) {
                        data.path!!.substringAfter("local_").toInt()
                    } else {
                        getLookupUriRawId(data)
                    }
                } else {
                    getContactUriRawId(data)
                }

                if (rawId != -1) {
                    contactId = rawId
                }
            }
        }

        if (contactId != 0) {
            ensureBackgroundThread {
                contact = ContactsHelper(this).getContactWithId(contactId, intent.getBooleanExtra(IS_PRIVATE, false))
                if (contact == null) {
                    toast(org.fossify.commons.R.string.unknown_error_occurred)
                    hideKeyboard()
                    finish()
                } else {
                    runOnUiThread {
                        gotContact()
                    }
                }
            }
        } else {
            gotContact()
        }
    }

    private fun gotContact() {
        binding.contactScrollview.beVisible()
        if (contact == null) {
            setupNewContact()
        } else {
            originalContactSource = contact!!.source
            originalRingtone = contact?.ringtone
        }

        val action = intent.action
        if (((contact!!.id == 0 && action == Intent.ACTION_INSERT) || action == ADD_NEW_CONTACT_NUMBER) && intent.extras != null) {
            val phoneNumber = getPhoneNumberFromIntent(intent)
            if (phoneNumber != null) {
                contact!!.phoneNumbers.add(PhoneNumber(phoneNumber, DEFAULT_PHONE_NUMBER_TYPE, "", phoneNumber.normalizePhoneNumber()))
            }

            val email = intent.getStringExtra(KEY_EMAIL)
            if (email != null) {
                contact!!.emails.add(Email(email, DEFAULT_EMAIL_TYPE, ""))
            }

            val firstName = intent.extras!!.get(KEY_NAME)
            if (firstName != null) {
                contact!!.firstName = firstName.toString()
            }

            val data = intent.extras!!.getParcelableArrayList<ContentValues>("data")
            if (data != null) {
                parseIntentData(data)
            }
        }

        setupViews()
    }

    private fun setupViews() {
        setupField(binding.contactFirstName, R.string.first_name, TYPE_NAME, NAME_MAX_LENGTH)
        setupField(binding.contactSurname, R.string.last_name, TYPE_NAME, NAME_MAX_LENGTH)
        setupField(binding.contactNumber, R.string.phone_number, InputType.TYPE_CLASS_PHONE)
        setupField(binding.contactEmail, R.string.email, TYPE_EMAIL)
        setupField(binding.contactAddressLine1, R.string.address_line_1, TYPE_STREET)
        setupField(binding.contactCity, R.string.city, TYPE_NAME)
        setupField(binding.contactState, R.string.region, TYPE_NAME)
        setupField(binding.contactZip, R.string.zip_code, InputType.TYPE_CLASS_NUMBER)
        setupNotesField()

        binding.contactFirstName.ebFieldInput.setText(contact!!.firstName)
        binding.contactSurname.ebFieldInput.setText(contact!!.surname)

        val firstNumber = contact!!.phoneNumbers.firstOrNull()
        binding.contactNumber.ebFieldInput.setText(firstNumber?.value ?: "")
        binding.contactNumber.ebFieldInput.tag = firstNumber?.normalizedNumber ?: ""

        binding.contactEmail.ebFieldInput.setText(contact!!.emails.firstOrNull()?.value ?: "")

        // the editor shows a single street line, so a stored multi-line street is joined into it
        // rather than having its extra lines quietly dropped the next time the contact is saved
        val address = contact!!.addresses.firstOrNull()
        val street = (address?.street?.ifEmpty { address.value } ?: "")
            .split("\n")
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()
        binding.contactAddressLine1.ebFieldInput.setText(street)
        binding.contactCity.ebFieldInput.setText(address?.city ?: "")
        binding.contactState.ebFieldInput.setText(address?.region ?: "")
        binding.contactZip.ebFieldInput.setText(address?.postcode ?: "")

        binding.contactNotes.ebFieldInput.setText(contact!!.notes)

        // every field starts in its resting state without animating, then animates from here on
        allFields.forEach { refreshFieldState(it, animate = false) }
        setupFocusToCompose()
        listOf(binding.contactFirstName, binding.contactSurname).forEach {
            it.ebFieldInput.doAfterTextChanged { updateContactTitle() }
        }
        updateContactTitle()

        updateAvatar()
        binding.contactAvatarHolder.setOnClickListener { trySetPhoto() }

        setOptionalFieldsExpanded(optionalFieldsExpanded || optionalFields.any { it.ebFieldInput.value.isNotEmpty() })
    }

    // hint, input type and length limits are the only things that differ between field groups;
    // everything visual comes from view_eb_field.xml so no field can drift from the others
    private fun setupField(field: ViewEbFieldBinding, hintResId: Int, inputType: Int, maxLength: Int = 0) {
        val label = getString(hintResId)
        field.ebFieldLabel.text = label
        field.ebFieldInput.apply {
            hint = label
            setInputType(inputType)
            isSingleLine = true
            setHorizontallyScrolling(true)
            if (maxLength > 0) {
                filters = arrayOf(InputFilter.LengthFilter(maxLength))
            }
            doAfterTextChanged { refreshFieldState(field, animate = true) }
        }
    }

    // Notes is the one paragraph field: it opens one line high, gains a line at a time as the
    // user types, and stops growing at five, scrolling inside itself past that
    private fun setupNotesField() {
        val field = binding.contactNotes
        val label = getString(R.string.notes)
        field.ebFieldLabel.text = label
        field.ebFieldInput.apply {
            hint = label
            setInputType(TYPE_PARAGRAPH)
            isSingleLine = false
            minLines = 1
            maxLines = NOTES_MAX_LINES
            setLineSpacing(0f, NOTES_LINE_SPACING_MULTIPLIER)
            isVerticalScrollBarEnabled = true
            // let the box itself take the drag once it is full, instead of the page scrolling
            setOnTouchListener { view, event ->
                if (view.canScrollVertically(1) || view.canScrollVertically(-1)) {
                    view.parent.requestDisallowInterceptTouchEvent(true)
                    if (event.action == MotionEvent.ACTION_UP) {
                        view.parent.requestDisallowInterceptTouchEvent(false)
                        view.performClick()
                    }
                }
                // the event still reaches the field itself, which places the caret as usual
                false
            }
            doAfterTextChanged { refreshFieldState(field, animate = true) }
        }

        // grow/shrink the box over .16s rather than snapping a line taller mid-sentence
        binding.contactOptionalHolder.layoutTransition = LayoutTransition().apply {
            enableTransitionType(LayoutTransition.CHANGING)
            disableTransitionType(LayoutTransition.APPEARING)
            disableTransitionType(LayoutTransition.DISAPPEARING)
            disableTransitionType(LayoutTransition.CHANGE_APPEARING)
            disableTransitionType(LayoutTransition.CHANGE_DISAPPEARING)
            setDuration(LayoutTransition.CHANGING, NOTES_GROW_DURATION_MS)
        }
    }

    // the caps label only exists while the field has content, and the text itself is heavier and
    // a notch larger than the placeholder it replaces
    private fun refreshFieldState(field: ViewEbFieldBinding, animate: Boolean) {
        val isFilled = field.ebFieldInput.value.isNotEmpty()

        field.ebFieldInput.apply {
            setTextSize(
                TypedValue.COMPLEX_UNIT_PX,
                resources.getDimension(if (isFilled) R.dimen.eb_text_field_value else R.dimen.eb_text_field_placeholder)
            )
            typeface = ResourcesCompat.getFont(
                this@EditContactActivity,
                if (isFilled) R.font.eb_poppins_bold else R.font.eb_poppins_semibold
            )
        }

        val label = field.ebFieldLabel
        if (isFilled == (label.visibility == View.VISIBLE)) {
            return
        }

        label.animate().cancel()
        if (!isFilled) {
            label.beGone()
            return
        }

        label.beVisible()
        if (animate) {
            label.alpha = 0f
            label.translationY = LABEL_ANIM_OFFSET_DP * density
            label.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(LABEL_ANIM_DURATION_MS)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .start()
        } else {
            label.alpha = 1f
            label.translationY = 0f
        }
    }

    private fun updateContactTitle() {
        val first = binding.contactFirstName.ebFieldInput.value
        val last = binding.contactSurname.ebFieldInput.value
        val name = listOf(first, last).filter { it.isNotEmpty() }.joinToString(" ")
        val title = name.ifEmpty { getString(R.string.new_contact) }

        binding.contactTitle.text = title
        // while composing, the header carries the name in the identity block's place, and it
        // tracks every keystroke; at rest the header goes back to plain "Contacts"
        if (isComposing) {
            binding.contactsHeader.headerLabel.text = title
        }
        updateAvatarGlyph()
    }

    // Focus-to-compose: the moment any field takes focus the identity
    // block collapses upward and Cancel/Save rises to sit under the header, freeing the screen
    // for the fields and the keyboard. Losing focus reverses it.
    private fun setupFocusToCompose() {
        binding.contactIdentityBlock.post {
            if (identityBlockHeight == 0) {
                identityBlockHeight = binding.contactIdentityBlock.height
            }
        }

        allFields.forEach { field ->
            field.ebFieldInput.setOnFocusChangeListener { _, hasFocus ->
                binding.root.removeCallbacks(collapseRunnable)
                if (hasFocus) {
                    setComposing(true)
                } else {
                    binding.root.postDelayed(collapseRunnable, COMPOSE_BLUR_GRACE_MS)
                }
            }
        }

        // A field keeps focus after the keyboard closes, so on its own the block would never
        // come back. Putting the keyboard away is how someone says they are done typing, so
        // that is what drops focus here - the spec's blur, in Android's terms.
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            if (!insets.isVisible(WindowInsetsCompat.Type.ime())) {
                currentFocus?.clearFocus()
            }

            // hand back to the default handling so the children still get their insets
            ViewCompat.onApplyWindowInsets(view, insets)
        }

        // installed last so it chains onto the focus listeners above rather than replacing them
        binding.contactScrollview.keepTypedLineClearOfKeyboard(
            resources.getDimensionPixelSize(R.dimen.eb_caret_keep_clear)
        )
    }

    private fun setComposing(composing: Boolean) {
        if (isComposing == composing) {
            return
        }

        isComposing = composing
        binding.contactsHeader.headerLabel.text = if (composing) {
            binding.contactTitle.text
        } else {
            getString(R.string.contacts_header_title)
        }

        // measure lazily: the first focus can land before the block has ever been laid out
        if (identityBlockHeight == 0) {
            identityBlockHeight = binding.contactIdentityBlock.height
        }

        composeAnimator?.cancel()
        val target = if (composing) 1f else 0f

        // reduce-motion: skip the tween and land on the end state
        if (!areSystemAnimationsEnabled) {
            applyComposeProgress(target)
            return
        }

        composeAnimator = ValueAnimator.ofFloat(composeProgress, target).apply {
            duration = COMPOSE_DURATION_MS
            interpolator = COMPOSE_EASING
            addUpdateListener { applyComposeProgress(it.animatedValue as Float) }
            start()
        }
    }

    // every animated value is derived from this one fraction, so nothing can drift out of sync
    private fun applyComposeProgress(progress: Float) {
        composeProgress = progress
        val restingHeight = identityBlockHeight

        binding.contactIdentityBlock.apply {
            // opacity finishes early (416ms of the 520ms) so the block is gone before it closes
            alpha = (1f - progress / COMPOSE_FADE_FRACTION).coerceIn(0f, 1f)
            translationY = -resources.getDimension(R.dimen.eb_identity_collapse_lift) * progress

            val verticalPadding = 1f - progress
            updatePadding(
                top = (resources.getDimension(R.dimen.eb_avatar_block_padding_top) * verticalPadding).toInt(),
                bottom = (resources.getDimension(R.dimen.eb_avatar_block_padding_bottom) * verticalPadding).toInt()
            )

            if (restingHeight > 0) {
                updateLayoutParams { height = ((1f - progress) * restingHeight).toInt() }
            }
        }

        val resting = resources.getDimension(R.dimen.eb_action_row_padding_vertical)
        val focused = resources.getDimension(R.dimen.eb_action_row_padding_vertical_focused)
        val rowPadding = (resting + (focused - resting) * progress).toInt()
        binding.contactButtonsHolder.updatePadding(top = rowPadding, bottom = rowPadding)
    }

    private fun updateAvatar() {
        if (contact!!.photoUri.isEmpty() && contact!!.photo == null) {
            showAvatarPlaceholder()
        } else {
            loadAvatar(contact!!.photoUri, contact!!.photo)
        }
    }

    // the lavender disc carries whichever of the three is available: the contact's own photo,
    // else the first letter of the name being typed, else the person glyph
    private fun updateAvatarGlyph() {
        val hasPhoto = currentContactPhotoPath.isNotEmpty() || contact?.photo != null
        val name = binding.contactFirstName.ebFieldInput.value.ifEmpty { binding.contactSurname.ebFieldInput.value }
        val initial = name.trim().firstOrNull()?.uppercaseChar()

        binding.contactPhoto.beVisibleIf(hasPhoto)
        binding.contactAvatarInitial.beVisibleIf(!hasPhoto && initial != null)
        binding.contactAvatarGlyph.beVisibleIf(!hasPhoto && initial == null)
        binding.contactAvatarInitial.text = initial?.toString() ?: ""
    }

    private fun showAvatarPlaceholder() {
        currentContactPhotoPath = ""
        contact?.photo = null
        binding.contactPhoto.setImageDrawable(null)
        updateAvatarGlyph()
    }

    private fun loadAvatar(path: String, bitmap: Bitmap? = null) {
        currentContactPhotoPath = path
        val options = RequestOptions()
            .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
            .circleCrop()

        Glide.with(this)
            .load(bitmap ?: path)
            .apply(options)
            .into(binding.contactPhoto)

        updateAvatarGlyph()
    }

    private fun setupNewContact() {
        originalContactSource = if (hasContactPermissions()) config.lastUsedContactSource else SMT_PRIVATE
        contact = getEmptyContact()

        // if the last used contact source is not available anymore, use the first available one. Could happen at ejecting SIM card
        ContactsHelper(this).getSaveableContactSources { sources ->
            val sourceNames = sources.map { it.name }
            if (!sourceNames.contains(originalContactSource)) {
                originalContactSource = sourceNames.first()
                contact?.source = originalContactSource
            }
        }
    }

    private fun saveContact() {
        if (isSaving || contact == null) {
            return
        }

        // a contact is identified by its name here, so a name is what Save requires
        val hasName = binding.contactFirstName.ebFieldInput.value.isNotEmpty() ||
            binding.contactSurname.ebFieldInput.value.isNotEmpty()
        if (!hasName) {
            showEbToast(getString(R.string.enter_a_name_first))
            return
        }

        val contactValues = fillContactValues()

        val oldPhotoUri = contact!!.photoUri
        val oldPrimary = contact!!.phoneNumbers.find { it.isPrimary }
        val newPrimary = contactValues.phoneNumbers.find { it.isPrimary }
        val primaryState = Pair(oldPrimary, newPrimary)

        contact = contactValues

        ensureBackgroundThread {
            config.lastUsedContactSource = contact!!.source
            when {
                contact!!.id == 0 -> insertNewContact(false)
                originalContactSource != contact!!.source -> insertNewContact(true)
                else -> {
                    val photoUpdateStatus = getPhotoUpdateStatus(oldPhotoUri, contact!!.photoUri)
                    updateContact(photoUpdateStatus, primaryState)
                }
            }
        }
    }

    // the screen edits only the fields it shows - any other data on the contact is preserved untouched
    private fun fillContactValues(): Contact {
        val phoneNumbers = ArrayList(contact!!.phoneNumbers.map { it.copy() })
        val newNumber = binding.contactNumber.ebFieldInput.value
        if (newNumber.isEmpty()) {
            if (phoneNumbers.isNotEmpty()) {
                phoneNumbers.removeAt(0)
            }
        } else {
            var normalizedNumber = newNumber.normalizePhoneNumber()

            // fix a glitch when the app thinks that a number changed because we fetched
            // normalized number +421903123456, then at getting it from the input field we get 0903123456, can happen at WhatsApp contacts
            val fetchedNormalizedNumber = binding.contactNumber.ebFieldInput.tag?.toString() ?: ""
            if (PhoneNumberUtils.compare(normalizedNumber, fetchedNormalizedNumber)) {
                normalizedNumber = fetchedNormalizedNumber
            }

            if (phoneNumbers.isEmpty()) {
                phoneNumbers.add(PhoneNumber(newNumber, DEFAULT_PHONE_NUMBER_TYPE, "", normalizedNumber))
            } else {
                phoneNumbers[0] = phoneNumbers[0].copy(value = newNumber, normalizedNumber = normalizedNumber)
            }
        }

        val emails = ArrayList(contact!!.emails.map { it.copy() })
        val newEmail = binding.contactEmail.ebFieldInput.value
        if (newEmail.isEmpty()) {
            if (emails.isNotEmpty()) {
                emails.removeAt(0)
            }
        } else if (emails.isEmpty()) {
            emails.add(Email(newEmail, DEFAULT_EMAIL_TYPE, ""))
        } else {
            emails[0] = emails[0].copy(value = newEmail)
        }

        val addresses = ArrayList(contact!!.addresses.map { it.copy() })
        val street = binding.contactAddressLine1.ebFieldInput.value
        val city = binding.contactCity.ebFieldInput.value
        val region = binding.contactState.ebFieldInput.value
        val postcode = binding.contactZip.ebFieldInput.value
        if (street.isEmpty() && city.isEmpty() && region.isEmpty() && postcode.isEmpty()) {
            if (addresses.isNotEmpty()) {
                addresses.removeAt(0)
            }
        } else {
            val existing = addresses.firstOrNull()
            val country = existing?.country ?: ""
            val pobox = existing?.pobox ?: ""
            val neighborhood = existing?.neighborhood ?: ""

            /* from DAVdroid */
            val lineLocality = arrayOf(postcode, city).filter { it.isNotEmpty() }.joinToString(" ")
            val lines = LinkedList<String>()
            street.split("\n").filterTo(lines) { it.isNotEmpty() }
            if (lineLocality.isNotEmpty()) lines += lineLocality
            if (region.isNotEmpty()) lines += region
            if (country.isNotEmpty()) lines += country.uppercase(Locale.getDefault())
            val formattedAddress = lines.joinToString("\n")

            val newAddress = Address(
                formattedAddress, existing?.type ?: DEFAULT_ADDRESS_TYPE, existing?.label ?: "",
                country, region, city, postcode, pobox, street, neighborhood
            )
            if (addresses.isEmpty()) {
                addresses.add(newAddress)
            } else {
                addresses[0] = newAddress
            }
        }

        return contact!!.copy(
            firstName = binding.contactFirstName.ebFieldInput.value,
            surname = binding.contactSurname.ebFieldInput.value,
            photoUri = currentContactPhotoPath,
            phoneNumbers = phoneNumbers,
            emails = emails,
            addresses = addresses,
            notes = binding.contactNotes.ebFieldInput.value
        )
    }

    private fun insertNewContact(deleteCurrentContact: Boolean) {
        isSaving = true
        if (!deleteCurrentContact) {
            toast(R.string.inserting)
        }

        if (ContactsHelper(this@EditContactActivity).insertContact(contact!!)) {
            if (deleteCurrentContact) {
                contact!!.source = originalContactSource
                ContactsHelper(this).deleteContact(contact!!, false) {
                    finishSaved(openSavedContact = true)
                }
            } else {
                finishSaved(openSavedContact = true)
            }
        } else {
            toast(org.fossify.commons.R.string.unknown_error_occurred)
        }
    }

    // after a save the user lands on the contact's view screen - unless this edit was opened
    // FROM that screen, which refreshes itself in onResume when we return to it
    private fun finishSaved(openSavedContact: Boolean) {
        setResult(Activity.RESULT_OK)
        hideKeyboard()

        if (intent.getBooleanExtra(LAUNCHED_FROM_VIEW_CONTACT, false)) {
            finish()
            return
        }

        if (!openSavedContact && contact!!.id != 0) {
            runOnUiThread {
                viewContact(contact!!)
                finish()
            }
            return
        }

        // a freshly inserted contact has no id on our side - look it up by what was just saved
        val savedFirstName = contact!!.firstName
        val savedSurname = contact!!.surname
        val savedNumber = contact!!.phoneNumbers.firstOrNull()?.normalizedNumber
        ContactsHelper(this).getContacts { contacts ->
            val saved = contacts.filter {
                it.firstName == savedFirstName && it.surname == savedSurname &&
                    (savedNumber == null || it.phoneNumbers.any { number -> number.normalizedNumber == savedNumber })
            }.maxByOrNull { it.id }

            if (saved != null) {
                viewContact(saved)
            }
            finish()
        }
    }

    private fun updateContact(photoUpdateStatus: Int, primaryState: Pair<PhoneNumber?, PhoneNumber?>) {
        isSaving = true
        if (ContactsHelper(this@EditContactActivity).updateContact(contact!!, photoUpdateStatus)) {
            val status = getPrimaryNumberStatus(primaryState.first, primaryState.second)
            if (status != PrimaryNumberStatus.UNCHANGED) {
                updateDefaultNumberForDuplicateContacts(primaryState, status) {
                    finishSaved(openSavedContact = false)
                }
            } else {
                finishSaved(openSavedContact = false)
            }
        } else {
            toast(org.fossify.commons.R.string.unknown_error_occurred)
        }
    }

    private fun updateDefaultNumberForDuplicateContacts(
        toggleState: Pair<PhoneNumber?, PhoneNumber?>,
        primaryStatus: PrimaryNumberStatus,
        callback: () -> Unit
    ) {
        val contactsHelper = ContactsHelper(this)

        contactsHelper.getDuplicatesOfContact(contact!!, false) { contacts ->
            ensureBackgroundThread {
                val displayContactSources = getVisibleContactSources()
                contacts.filter { displayContactSources.contains(it.source) }.forEach { contact ->
                    val duplicate = contactsHelper.getContactWithId(contact.id, contact.isPrivate())
                    if (duplicate != null) {
                        if (primaryStatus == PrimaryNumberStatus.UNSTARRED) {
                            val number = duplicate.phoneNumbers.find { it.normalizedNumber == toggleState.first!!.normalizedNumber }
                            number?.isPrimary = false
                        } else if (primaryStatus == PrimaryNumberStatus.STARRED) {
                            val number = duplicate.phoneNumbers.find { it.normalizedNumber == toggleState.second!!.normalizedNumber }
                            if (number != null) {
                                duplicate.phoneNumbers.forEach {
                                    it.isPrimary = false
                                }
                                number.isPrimary = true
                            }
                        }

                        contactsHelper.updateContact(duplicate, PHOTO_UNCHANGED)
                    }
                }

                runOnUiThread {
                    callback.invoke()
                }
            }
        }
    }

    private fun getPrimaryNumberStatus(oldPrimary: PhoneNumber?, newPrimary: PhoneNumber?): PrimaryNumberStatus {
        return if (oldPrimary != null && newPrimary != null && oldPrimary != newPrimary) {
            PrimaryNumberStatus.STARRED
        } else if (oldPrimary == null && newPrimary != null) {
            PrimaryNumberStatus.STARRED
        } else if (oldPrimary != null && newPrimary == null) {
            PrimaryNumberStatus.UNSTARRED
        } else {
            PrimaryNumberStatus.UNCHANGED
        }
    }

    private fun getPhotoUpdateStatus(oldUri: String, newUri: String): Int {
        return if (oldUri.isEmpty() && newUri.isNotEmpty()) {
            PHOTO_ADDED
        } else if (oldUri.isNotEmpty() && newUri.isEmpty()) {
            PHOTO_REMOVED
        } else if (oldUri != newUri) {
            PHOTO_CHANGED
        } else {
            PHOTO_UNCHANGED
        }
    }

    private fun trySetPhoto() {
        val items = arrayListOf(
            RadioItem(TAKE_PHOTO, getString(org.fossify.commons.R.string.take_photo)),
            RadioItem(CHOOSE_PHOTO, getString(org.fossify.commons.R.string.choose_photo))
        )

        if (currentContactPhotoPath.isNotEmpty() || contact!!.photo != null) {
            items.add(RadioItem(REMOVE_PHOTO, getString(R.string.remove_photo)))
        }

        RadioGroupDialog(this, items) {
            when (it as Int) {
                TAKE_PHOTO -> startTakePhotoIntent()
                CHOOSE_PHOTO -> startChoosePhotoIntent()
                else -> showAvatarPlaceholder()
            }
        }
    }

    private fun startCropPhotoIntent(primaryUri: Uri?, backupUri: Uri?) {
        if (primaryUri == null) {
            toast(org.fossify.commons.R.string.unknown_error_occurred)
            return
        }

        var imageUri = primaryUri
        var bitmap = MediaStore.Images.Media.getBitmap(contentResolver, primaryUri)
        if (bitmap == null) {
            imageUri = backupUri
            try {
                bitmap = MediaStore.Images.Media.getBitmap(contentResolver, backupUri) ?: return
            } catch (e: Exception) {
                showErrorToast(e)
                return
            }

            // we might have received an URI which we have no permission to send further, so just copy the received image in a new uri (for example from Google Photos)
            val newFile = getCachePhoto()
            val fos = newFile.outputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 100, fos)
            imageUri = getCachePhotoUri(newFile)
        }

        hideKeyboard()
        lastPhotoIntentUri = getCachePhotoUri()
        Intent("com.android.camera.action.CROP").apply {
            setDataAndType(imageUri, "image/*")
            putExtra(MediaStore.EXTRA_OUTPUT, lastPhotoIntentUri)
            putExtra("outputX", 512)
            putExtra("outputY", 512)
            putExtra("aspectX", 1)
            putExtra("aspectY", 1)
            putExtra("crop", "true")
            putExtra("scale", "true")
            putExtra("scaleUpIfNeeded", "true")
            clipData = ClipData("Attachment", arrayOf("text/primaryUri-list"), ClipData.Item(lastPhotoIntentUri))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)

            try {
                startActivityForResult(this, INTENT_CROP_PHOTO)
            } catch (e: ActivityNotFoundException) {
                toast(org.fossify.commons.R.string.no_app_found)
            } catch (e: Exception) {
                showErrorToast(e)
            }
        }
    }

    private fun startTakePhotoIntent() {
        hideKeyboard()
        val uri = getCachePhotoUri()
        lastPhotoIntentUri = uri
        Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
            putExtra(MediaStore.EXTRA_OUTPUT, uri)

            try {
                startActivityForResult(this, INTENT_TAKE_PHOTO)
            } catch (e: ActivityNotFoundException) {
                toast(org.fossify.commons.R.string.no_app_found)
            } catch (e: Exception) {
                showErrorToast(e)
            }
        }
    }

    private fun startChoosePhotoIntent() {
        hideKeyboard()
        val uri = getCachePhotoUri()
        lastPhotoIntentUri = uri
        Intent(Intent.ACTION_PICK).apply {
            type = "image/*"
            clipData = ClipData("Attachment", arrayOf("text/uri-list"), ClipData.Item(uri))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            putExtra(MediaStore.EXTRA_OUTPUT, uri)

            try {
                startActivityForResult(this, INTENT_CHOOSE_PHOTO)
            } catch (e: ActivityNotFoundException) {
                toast(org.fossify.commons.R.string.no_app_found)
            } catch (e: Exception) {
                showErrorToast(e)
            }
        }
    }

    private fun parseIntentData(data: ArrayList<ContentValues>) {
        data.forEach {
            when (it.get(StructuredName.MIMETYPE)) {
                CommonDataKinds.Email.CONTENT_ITEM_TYPE -> parseEmail(it)
                StructuredPostal.CONTENT_ITEM_TYPE -> parseAddress(it)
                CommonDataKinds.Organization.CONTENT_ITEM_TYPE -> parseOrganization(it)
                CommonDataKinds.Event.CONTENT_ITEM_TYPE -> parseEvent(it)
                Website.CONTENT_ITEM_TYPE -> parseWebsite(it)
                Note.CONTENT_ITEM_TYPE -> parseNote(it)
            }
        }
    }

    private fun parseEmail(contentValues: ContentValues) {
        val type = contentValues.getAsInteger(CommonDataKinds.Email.DATA2) ?: DEFAULT_EMAIL_TYPE
        val emailValue = contentValues.getAsString(CommonDataKinds.Email.DATA1) ?: return
        val email = Email(emailValue, type, "")
        contact!!.emails.add(email)
    }

    private fun parseAddress(contentValues: ContentValues) {
        val type = contentValues.getAsInteger(StructuredPostal.DATA2) ?: DEFAULT_ADDRESS_TYPE
        val addressValue = contentValues.getAsString(StructuredPostal.DATA4)
            ?: contentValues.getAsString(StructuredPostal.DATA1) ?: return
        val country = contentValues.getAsString(StructuredPostal.COUNTRY)
        val region = contentValues.getAsString(StructuredPostal.REGION)
        val city = contentValues.getAsString(StructuredPostal.CITY)
        val postcode = contentValues.getAsString(StructuredPostal.POSTCODE)
        val pobox = contentValues.getAsString(StructuredPostal.POBOX)
        val street = contentValues.getAsString(StructuredPostal.STREET)
        val neighborhood = contentValues.getAsString(StructuredPostal.NEIGHBORHOOD)
        val address = Address(addressValue, type, "", country, region, city, postcode, pobox, street, neighborhood)
        contact!!.addresses.add(address)
    }

    private fun parseOrganization(contentValues: ContentValues) {
        val company = contentValues.getAsString(CommonDataKinds.Organization.DATA1) ?: ""
        val jobPosition = contentValues.getAsString(CommonDataKinds.Organization.DATA4) ?: ""
        contact!!.organization = Organization(company, jobPosition)
    }

    private fun parseEvent(contentValues: ContentValues) {
        val type = contentValues.getAsInteger(CommonDataKinds.Event.DATA2) ?: DEFAULT_EVENT_TYPE
        val eventValue = contentValues.getAsString(CommonDataKinds.Event.DATA1) ?: return
        val event = Event(eventValue, type)
        contact!!.events.add(event)
    }

    private fun parseWebsite(contentValues: ContentValues) {
        val website = contentValues.getAsString(Website.DATA1) ?: return
        contact!!.websites.add(website)
    }

    private fun parseNote(contentValues: ContentValues) {
        val note = contentValues.getAsString(Note.DATA1) ?: return
        contact!!.notes = note
    }

    override fun customRingtoneSelected(ringtonePath: String) {
        contact!!.ringtone = ringtonePath
    }

    override fun systemRingtoneSelected(uri: Uri?) {
        contact!!.ringtone = uri?.toString() ?: ""
    }
}
