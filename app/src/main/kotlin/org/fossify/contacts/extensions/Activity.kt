package org.fossify.contacts.extensions

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.dialogs.RadioGroupDialog
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.getContrastColor
import org.fossify.commons.extensions.getFileOutputStream
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getPublicContactSourceSync
import org.fossify.commons.extensions.getTempFile
import org.fossify.commons.extensions.getVisibleContactSources
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.extensions.launchActivityIntent
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.commons.extensions.sharePathIntent
import org.fossify.commons.extensions.showErrorToast
import org.fossify.commons.extensions.toFileDirItem
import org.fossify.commons.extensions.toast
import org.fossify.commons.extensions.tryInitiateCall
import org.fossify.commons.helpers.CONTACT_ID
import org.fossify.commons.helpers.ContactsHelper
import org.fossify.commons.helpers.IS_PRIVATE
import org.fossify.commons.helpers.ON_CLICK_CALL_CONTACT
import org.fossify.commons.helpers.ON_CLICK_EDIT_CONTACT
import org.fossify.commons.helpers.ON_CLICK_VIEW_CONTACT
import org.fossify.commons.helpers.PERMISSION_CALL_PHONE
import org.fossify.commons.helpers.SMT_PRIVATE
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.models.RadioItem
import org.fossify.commons.models.contacts.Contact
import org.fossify.contacts.BuildConfig
import org.fossify.contacts.R
import org.fossify.contacts.activities.EditContactActivity
import org.fossify.contacts.activities.SimpleActivity
import org.fossify.contacts.activities.ViewContactActivity
import org.fossify.contacts.databinding.DialogYesNoConfirmationBinding
import org.fossify.contacts.dialogs.ImportContactsDialog
import org.fossify.contacts.helpers.DEFAULT_FILE_NAME
import org.fossify.contacts.helpers.VcfExporter

// Plain yes/no confirmation popup:
// bold centered question as the title (no separate message line), two custom MyTextView pill
// "buttons" side by side (left = negative/dismiss, right = affirmative/confirm), each inverting
// fill/outline + content color on press per 01-button-press-feedback.md. Mirrors
// ContactActivity.showEmergencyCallDialog()'s "Call 911?" dialog, generalized so every plain
// yes/no confirmation in the app (e.g. delete confirmations) can share one implementation instead
// of duplicating the GradientDrawable/StateListDrawable press-invert code per call site.
fun BaseSimpleActivity.showYesNoConfirmationDialog(
    question: String,
    negativeText: String = getString(org.fossify.commons.R.string.cancel),
    positiveText: String = getString(org.fossify.commons.R.string.yes),
    color: Int = getProperPrimaryColor(),
    onConfirm: () -> Unit
) {
    val binding = DialogYesNoConfirmationBinding.inflate(layoutInflater)
    val contrastColor = color.getContrastColor()

    binding.dialogConfirmationTitle.text = question
    binding.dialogConfirmationNegative.text = negativeText
    binding.dialogConfirmationPositive.text = positiveText

    val density = resources.displayMetrics.density
    fun pill(fillColor: Int, strokeColor: Int?) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 12 * density
        setColor(fillColor)
        if (strokeColor != null) {
            setStroke((2 * density).toInt(), strokeColor)
        }
    }

    fun pressedColorStateList(pressed: Int, default: Int) = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_pressed), intArrayOf()),
        intArrayOf(pressed, default)
    )

    val outlined = { pill(Color.WHITE, color) }
    val filled = { pill(color, null) }

    binding.dialogConfirmationNegative.background = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), filled())
        addState(intArrayOf(), outlined())
    }
    binding.dialogConfirmationNegative.setTextColor(pressedColorStateList(pressed = contrastColor, default = color))

    binding.dialogConfirmationPositive.background = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), outlined())
        addState(intArrayOf(), filled())
    }
    binding.dialogConfirmationPositive.setTextColor(pressedColorStateList(pressed = color, default = contrastColor))

    getAlertDialogBuilder().apply {
        setupDialogStuff(binding.root, this) { dialog ->
            binding.dialogConfirmationNegative.setOnClickListener {
                dialog.dismiss()
            }
            binding.dialogConfirmationPositive.setOnClickListener {
                dialog.dismiss()
                onConfirm()
            }
        }
    }
}

// Transient message pill: dark, 28dp off the bottom, 18sp white text, gone again after 1900ms. The platform toast cannot be styled this way, and its own text
// is too small to read for the people this suite is built for, so screens that need a transient
// message use this instead. Lives here rather than in one screen's layout so any activity can
// call it; the pill is added to the content root and removed when it expires.
private const val EB_TOAST_DURATION_MS = 1900L

fun Activity.showEbToast(text: String) {
    val root = findViewById<FrameLayout>(android.R.id.content) ?: return
    // an existing pill is replaced rather than stacked, so a fast double-tap shows one message
    root.findViewById<View>(R.id.eb_toast_label)?.let { root.removeView(it) }

    val toast = layoutInflater.inflate(R.layout.view_eb_toast, root, false) as TextView
    toast.text = text

    // the content root runs under the system bars, so the 28dp gap is measured from the top of
    // the navigation bar rather than the bottom of the screen
    val systemBottom = ViewCompat.getRootWindowInsets(root)
        ?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
        ?.bottom ?: 0

    val margin = resources.getDimensionPixelSize(R.dimen.eb_toast_margin_horizontal)
    toast.layoutParams = FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT,
        FrameLayout.LayoutParams.WRAP_CONTENT,
        Gravity.BOTTOM
    ).apply {
        leftMargin = margin
        rightMargin = margin
        bottomMargin = resources.getDimensionPixelSize(R.dimen.eb_toast_margin_bottom) + systemBottom
    }

    root.addView(toast)
    toast.postDelayed({ (toast.parent as? ViewGroup)?.removeView(toast) }, EB_TOAST_DURATION_MS)
}

fun SimpleActivity.startCallIntent(recipient: String) {
    handlePermission(PERMISSION_CALL_PHONE) {
        val action = if (it) Intent.ACTION_CALL else Intent.ACTION_DIAL
        Intent(action).apply {
            data = Uri.fromParts("tel", recipient, null)
            launchActivityIntent(this)
        }
    }
}

fun SimpleActivity.showContactSourcePicker(currentSource: String, callback: (newSource: String) -> Unit) {
    ContactsHelper(this).getSaveableContactSources { sources ->
        val items = ArrayList<RadioItem>()
        var sourceNames = sources.map { it.name }
        var currentSourceIndex = sourceNames.indexOfFirst { it == currentSource }
        sourceNames = sources.map { it.publicName }

        sourceNames.forEachIndexed { index, account ->
            items.add(RadioItem(index, account))
            if (currentSource == SMT_PRIVATE && account == getString(R.string.phone_storage_hidden)) {
                currentSourceIndex = index
            }
        }

        runOnUiThread {
            RadioGroupDialog(this, items, currentSourceIndex) {
                callback(sources[it as Int].name)
            }
        }
    }
}

fun BaseSimpleActivity.shareContacts(contacts: ArrayList<Contact>) {
    val filename = if (contacts.size == 1) {
        "${contacts.first().getNameToDisplay()}.vcf"
    } else {
        DEFAULT_FILE_NAME
    }

    val file = getTempFile(filename)
    if (file == null) {
        toast(org.fossify.commons.R.string.unknown_error_occurred)
        return
    }

    getFileOutputStream(file.toFileDirItem(this), true) {
        VcfExporter().exportContacts(
            context = this,
            outputStream = it,
            contacts = contacts,
            showExportingToast = false
        ) {
            if (it == VcfExporter.ExportResult.EXPORT_OK) {
                sharePathIntent(file.absolutePath, BuildConfig.APPLICATION_ID)
            } else {
                showErrorToast("$it")
            }
        }
    }
}

fun SimpleActivity.handleGenericContactClick(contact: Contact) {
    when (config.onContactClick) {
        ON_CLICK_CALL_CONTACT -> callContact(contact)
        ON_CLICK_VIEW_CONTACT -> viewContact(contact)
        ON_CLICK_EDIT_CONTACT -> editContact(contact, config.mergeDuplicateContacts)
    }
}

fun SimpleActivity.callContact(contact: Contact) {
    hideKeyboard()
    if (contact.phoneNumbers.isNotEmpty()) {
        tryInitiateCall(contact) { startCallIntent(it) }
    } else {
        toast(org.fossify.commons.R.string.no_phone_number_found)
    }
}

fun Activity.viewContact(contact: Contact) {
    hideKeyboard()
    Intent(applicationContext, ViewContactActivity::class.java).apply {
        putExtra(CONTACT_ID, contact.id)
        putExtra(IS_PRIVATE, contact.isPrivate())
        startActivity(this)
    }
}

fun Activity.editContact(contact: Contact, isMergedDuplicate: Boolean) {
    if (!isMergedDuplicate) {
        editContact(contact)
    } else {
        ContactsHelper(this).getContactSources { contactSources ->
            getDuplicateContacts(contact, true) { contacts ->
                if (contacts.size == 1) {
                    runOnUiThread {
                        editContact(contacts.first())
                    }
                } else {
                    val items = ArrayList(contacts.mapIndexed { index, contact ->
                        var source = getPublicContactSourceSync(contact.source, contactSources)
                        if (source == "") {
                            source = getString(R.string.phone_storage)
                        }
                        RadioItem(index, source, contact)
                    }.sortedBy { it.title })

                    runOnUiThread {
                        RadioGroupDialog(
                            activity = this,
                            items = items,
                            titleId = R.string.select_account,
                        ) {
                            editContact(it as Contact)
                        }
                    }
                }
            }
        }
    }
}

fun Activity.getDuplicateContacts(contact: Contact, includeCurrent: Boolean, callback: (duplicateContacts: ArrayList<Contact>) -> Unit) {
    val duplicateContacts = ArrayList<Contact>()
    if (includeCurrent) {
        duplicateContacts.add(contact)
    }
    ContactsHelper(this).getDuplicatesOfContact(contact, false) { contacts ->
        ensureBackgroundThread {
            val displayContactSources = getVisibleContactSources()
            contacts.filter { displayContactSources.contains(it.source) }.forEach {
                val duplicate = ContactsHelper(this).getContactWithId(it.id, it.isPrivate())
                if (duplicate != null) {
                    duplicateContacts.add(duplicate)
                }
            }
            callback(duplicateContacts)
        }
    }
}

fun Activity.editContact(contact: Contact) {
    hideKeyboard()
    Intent(applicationContext, EditContactActivity::class.java).apply {
        putExtra(CONTACT_ID, contact.id)
        putExtra(IS_PRIVATE, contact.isPrivate())
        startActivity(this)
    }
}

fun SimpleActivity.tryImportContactsFromFile(uri: Uri, callback: (Boolean) -> Unit) {
    when (uri.scheme) {
        "file" -> showImportContactsDialog(uri.path!!, callback)
        "content" -> {
            try {
                val tempFile = copyUriToTempFile(uri, "import-${System.currentTimeMillis()}-$DEFAULT_FILE_NAME")
                if (tempFile == null) {
                    toast(org.fossify.commons.R.string.unknown_error_occurred)
                    return
                }

                showImportContactsDialog(tempFile.absolutePath, callback)
            } catch (e: Exception) {
                showErrorToast(e)
            }
        }

        else -> toast(org.fossify.commons.R.string.invalid_file_format)
    }
}

fun SimpleActivity.showImportContactsDialog(path: String, callback: (Boolean) -> Unit) {
    ImportContactsDialog(this, path, callback)
}
