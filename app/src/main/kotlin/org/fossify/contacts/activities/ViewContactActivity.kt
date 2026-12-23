package org.fossify.contacts.activities

import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.Intent
import android.media.AudioManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.view.View
import android.view.WindowManager
import android.widget.RelativeLayout
import androidx.core.view.isVisible
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.bitmap.FitCenter
import com.bumptech.glide.load.resource.bitmap.RoundedCorners
import com.bumptech.glide.request.RequestOptions
import org.fossify.commons.dialogs.CallConfirmationDialog
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.dialogs.SelectAlarmSoundDialog
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.*
import org.fossify.commons.models.PhoneNumber
import org.fossify.commons.models.contacts.*
import org.fossify.contacts.R
import org.fossify.contacts.databinding.*
import org.fossify.contacts.dialogs.ChooseSocialDialog
import org.fossify.contacts.dialogs.ManageVisibleFieldsDialog
import org.fossify.contacts.extensions.*
import org.fossify.contacts.helpers.*
import java.util.Locale

class ViewContactActivity : ContactActivity() {
    private var isViewIntent = false
    private var wasEditLaunched = false
    private var duplicateContacts = ArrayList<Contact>()
    private var contactSources = ArrayList<ContactSource>()
    private var showFields = 0
    private var fullContact: Contact? = null    // contact with all fields filled from duplicates
    private var duplicateInitialized = false
    private val mergeDuplicate: Boolean get() = config.mergeDuplicateContacts
    private val binding by viewBinding(ActivityViewContactBinding::inflate)

    companion object {
        private const val COMPARABLE_PHONE_NUMBER_LENGTH = 9
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)

        if (checkAppSideloading()) {
            return
        }

        setupEdgeToEdge(padBottomSystem = listOf(binding.contactScrollview))

        showFields = config.showContactFields
        setupMenu()
    }

    override fun onResume() {
        super.onResume()
        isViewIntent = intent.action == ContactsContract.QuickContact.ACTION_QUICK_CONTACT || intent.action == Intent.ACTION_VIEW
        if (isViewIntent) {
            handlePermission(PERMISSION_READ_CONTACTS) {
                if (it) {
                    ensureBackgroundThread {
                        initContact()
                    }
                } else {
                    toast(org.fossify.commons.R.string.no_contacts_permission)
                    finish()
                }
            }
        } else {
            ensureBackgroundThread {
                initContact()
            }
        }
    }

    override fun onBackPressedCompat(): Boolean {
        return if (binding.contactPhotoBig.alpha == 1f) {
            hideBigContactPhoto()
            true
        } else {
            false
        }
    }

    private fun setupMenu() {
        binding.contactToolbar.menu.apply {
            findItem(R.id.share).setOnMenuItemClickListener {
                if (fullContact != null) {
                    shareContact(fullContact!!)
                }
                true
            }

            findItem(R.id.edit).setOnMenuItemClickListener {
                if (contact != null) {
                    launchEditContact(contact!!, false)
                }
                true
            }

            findItem(R.id.open_with).setOnMenuItemClickListener {
                openWith()
                true
            }

            findItem(R.id.delete).setOnMenuItemClickListener {
                deleteContactWithMergeLogic()
                true
            }

            findItem(R.id.manage_visible_fields).setOnMenuItemClickListener {
                ManageVisibleFieldsDialog(this@ViewContactActivity) {
                    showFields = config.showContactFields
                    ensureBackgroundThread {
                        initContact()
                    }
                }
                true
            }
        }

        binding.contactToolbar.menu.apply {
            findItem(R.id.edit).isVisible = false
            findItem(R.id.share).isVisible = false
            findItem(R.id.delete).isVisible = false
        }

        binding.contactActionEdit.setTextColor(getProperTextColor())
        binding.contactActionShare.setTextColor(getProperTextColor())
        binding.contactActionDelete.setTextColor(android.graphics.Color.rgb(255, 59, 48))
        binding.contactActionEdit.setOnClickListener {
            if (contact != null) {
                launchEditContact(contact!!, false)
            }
        }
        binding.contactActionShare.setOnClickListener {
            if (fullContact != null) {
                shareContact(fullContact!!)
            }
        }
        binding.contactActionDelete.setOnClickListener {
            deleteContactWithMergeLogic()
        }

        binding.contactToolbar.setNavigationOnClickListener {
            finish()
        }
    }

    private fun initContact() {
        var wasLookupKeyUsed = false
        var contactId: Int
        try {
            contactId = intent.getIntExtra(CONTACT_ID, 0)
        } catch (e: Exception) {
            return
        }

        if (contactId == 0 && isViewIntent) {
            val data = intent.data
            if (data != null) {
                val rawId = if (data.path!!.contains("lookup")) {
                    val lookupKey = getLookupKeyFromUri(data)
                    if (lookupKey != null) {
                        contact = ContactsHelper(this).getContactWithLookupKey(lookupKey)
                        fullContact = contact
                        wasLookupKeyUsed = true
                    }

                    getLookupUriRawId(data)
                } else {
                    getContactUriRawId(data)
                }

                if (rawId != -1) {
                    contactId = rawId
                }
            }
        }

        if (contactId != 0 && !wasLookupKeyUsed) {
            contact = ContactsHelper(this).getContactWithId(contactId, intent.getBooleanExtra(IS_PRIVATE, false))
            fullContact = contact

            if (contact == null) {
                if (!wasEditLaunched) {
                    toast(org.fossify.commons.R.string.unknown_error_occurred)
                }
                finish()
            } else {
                runOnUiThread {
                    gotContact()
                }
            }
        } else {
            if (contact == null) {
                finish()
            } else {
                runOnUiThread {
                    gotContact()
                }
            }
        }
    }

    private fun gotContact() {
        if (isDestroyed || isFinishing) {
            return
        }

        binding.contactScrollview.beVisible()
        binding.contactWrapper.viewTreeObserver.addOnGlobalLayoutListener {
            styleViewPage()
            tintHeader(binding.contactToolbar, binding.contactToggleFavorite, binding.contactSendSms,
                binding.contactStartCall, binding.contactSendEmail)
        }
        binding.contactScrollview.viewTreeObserver.addOnScrollChangedListener {
            binding.contactAppbar.translationY = -binding.contactScrollview.scrollY.toFloat()
        }
        binding.contactPhoto.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: android.view.View, outline: android.graphics.Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }
        binding.contactPhoto.clipToOutline = true
        setupViewContact()
        binding.contactSendSms.beVisibleIf(contact!!.phoneNumbers.isNotEmpty())
        binding.contactStartCall.beVisibleIf(contact!!.phoneNumbers.isNotEmpty())
        binding.contactSendEmail.beVisibleIf(contact!!.emails.isNotEmpty())

        if (contact!!.photoUri.isEmpty() && contact!!.photo == null) {
            showPhotoPlaceholder(binding.contactPhoto)
            showAnimatedAvatar()
            binding.contactPhotoBottomShadow.beGone()
        } else {
            updateContactPhoto(contact!!.photoUri, binding.contactPhoto, binding.contactPhotoBottomShadow, contact!!.photo)
            val options = RequestOptions()
                .transform(FitCenter(), RoundedCorners(resources.getDimension(org.fossify.commons.R.dimen.normal_margin).toInt()))

            Glide.with(this)
                .load(contact!!.photo ?: currentContactPhotoPath)
                .apply(options)
                .into(binding.contactPhotoBig)

            binding.contactPhoto.setOnClickListener {
                binding.contactPhotoBig.alpha = 0f
                binding.contactPhotoBig.beVisible()
                binding.contactPhotoBig.animate().alpha(1f).start()
            }

            binding.contactPhotoBig.setOnClickListener {
                hideBigContactPhoto()
            }
        }

        val textColor = getProperTextColor()
        arrayOf(
            binding.contactNameImage, binding.contactNumbersImage, binding.contactEmailsImage, binding.contactAddressesImage, binding.contactImsImage,
            binding.contactEventsImage, binding.contactSourceImage, binding.contactNotesImage, binding.contactRingtoneImage, binding.contactOrganizationImage,
            binding.contactWebsitesImage, binding.contactGroupsImage
        ).forEach {
            it.applyColorFilter(textColor)
        }

        binding.contactSendSms.setOnClickListener { trySendSMS() }
        binding.contactStartCall.setOnClickListener { tryInitiateCall(contact!!) { startCallIntent(it) } }
        binding.contactSendEmail.setOnClickListener { trySendEmail() }

        binding.contactSendSms.setOnLongClickListener { toast(org.fossify.commons.R.string.send_sms); true; }
        binding.contactStartCall.setOnLongClickListener { toast(org.fossify.commons.R.string.call_contact); true; }
        binding.contactSendEmail.setOnLongClickListener { toast(org.fossify.commons.R.string.send_email); true; }

        updateTextColors(binding.contactScrollview)
        addButtonLabels()
        addSocialButtons()
        tintFromPhoto()
        binding.contactToolbar.menu.findItem(R.id.open_with).isVisible = contact?.isPrivate() == false
    }

    private fun showAnimatedAvatar() {
        val avatar = getDrawable(org.fossify.contacts.R.drawable.ios_avatar) as android.graphics.drawable.AnimationDrawable
        binding.contactPhoto.setImageDrawable(avatar)
        avatar.setEnterFadeDuration(1200)
        avatar.setExitFadeDuration(1200)
        avatar.start()
    }

    private fun addSocialButtons() {
        val holder = binding.contactActionsHolder
        for (i in holder.childCount - 1 downTo 0) {
            if (holder.getChildAt(i).tag == "social") holder.removeViewAt(i)
        }
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val added = HashSet<String>()
        for (i in 0 until binding.contactSourcesHolder.childCount) {
            val row = binding.contactSourcesHolder.getChildAt(i)
            val name = row.findViewById<android.widget.TextView>(org.fossify.contacts.R.id.contact_source).text.toString()
            val source = row.findViewById<android.widget.ImageView>(org.fossify.contacts.R.id.contact_source_image)
            if (name.lowercase() !in listOf("whatsapp", "signal", "telegram") || !added.add(name.lowercase())) continue
            val column = android.widget.LinearLayout(this)
            column.tag = "social"
            column.orientation = android.widget.LinearLayout.VERTICAL
            column.gravity = android.view.Gravity.CENTER
            column.setBackgroundResource(org.fossify.contacts.R.drawable.ios_card)
            val icon = android.widget.ImageView(this)
            icon.setImageDrawable(source.drawable)
            column.addView(icon, android.widget.LinearLayout.LayoutParams(dp(28), dp(28)))
            val label = android.widget.TextView(this)
            label.text = name
            label.textSize = 11f
            label.maxLines = 1
            label.gravity = android.view.Gravity.CENTER
            label.setTextColor(getProperTextColor())
            column.addView(label)
            column.setOnClickListener { source.performClick() }
            val params = android.widget.LinearLayout.LayoutParams(dp(64), dp(60))
            params.marginStart = dp(3)
            params.marginEnd = dp(3)
            holder.addView(column, params)
        }
        addIMButtons(added)
    }

    // Buttons for Telegram, WhatsApp and Signal saved under instant messaging
    private fun addIMButtons(added: HashSet<String>) {
        val holder = binding.contactActionsHolder
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val apps = mapOf(
            "telegram" to listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram"),
            "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
            "signal" to listOf("org.thoughtcrime.securesms")
        )

        // Read the rows on screen, which include entries from linked accounts
        for (index in 0 until binding.contactImsHolder.childCount) {
            val row = binding.contactImsHolder.getChildAt(index)
            val name = row.findViewById<android.widget.TextView>(org.fossify.contacts.R.id.contact_im_type).text.toString()
            val address = row.findViewById<android.widget.TextView>(org.fossify.contacts.R.id.contact_im).text.toString()
            val key = name.lowercase()
            val packages = apps[key] ?: continue
            if (!added.add(key)) continue
            val installed = packages.firstOrNull { packageManager.getLaunchIntentForPackage(it) != null }

            val column = android.widget.LinearLayout(this)
            column.tag = "social"
            column.orientation = android.widget.LinearLayout.VERTICAL
            column.gravity = android.view.Gravity.CENTER
            column.setBackgroundResource(org.fossify.contacts.R.drawable.ios_card)
            val icon = android.widget.ImageView(this)
            icon.setImageDrawable(
                if (installed != null) packageManager.getApplicationIcon(installed)
                else binding.contactSendSms.drawable?.constantState?.newDrawable()
            )
            if (installed == null) icon.setColorFilter(getProperTextColor())
            column.addView(icon, android.widget.LinearLayout.LayoutParams(dp(28), dp(28)))
            val label = android.widget.TextView(this)
            label.text = name
            label.textSize = 11f
            label.maxLines = 1
            label.gravity = android.view.Gravity.CENTER
            label.setTextColor(getProperTextColor())
            column.addView(label)
            column.setOnClickListener {
                if (installed != null) openIMApp(key, installed, address)
            }
            val params = android.widget.LinearLayout.LayoutParams(dp(64), dp(60))
            params.marginStart = dp(3)
            params.marginEnd = dp(3)
            holder.addView(column, params)
        }

        // Narrower buttons when there are many, so they all fit
        val width = if (holder.childCount > 5) dp(52) else dp(64)
        for (i in 0 until holder.childCount) {
            val child = holder.getChildAt(i)
            child.layoutParams = child.layoutParams.apply { this.width = width }
        }
    }

    private fun openIMApp(app: String, packageName: String, value: String) {
        val entry = value.trim()
        val isNumber = entry.isNotEmpty() && entry.all { it.isDigit() || it in "+ -()" }
        val saved = contact!!.phoneNumbers.sortedByDescending { it.isPrimary }.map { it.normalizedNumber }
        val number = (if (isNumber) listOf(entry) else saved)
            .map { n -> n.filter { it.isDigit() || it == '+' } }
            .firstOrNull { it.startsWith("+") }
        val username = entry.removePrefix("@")

        val link = when {
            app == "telegram" && !isNumber && username.isNotEmpty() -> "tg://resolve?domain=" + android.net.Uri.encode(username)
            number == null -> null
            app == "telegram" -> "tg://resolve?phone=" + number.removePrefix("+")
            app == "whatsapp" -> "https://wa.me/" + number.removePrefix("+")
            else -> "https://signal.me/#p/$number"
        }

        val chat = link?.let {
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(it)).setPackage(packageName)
        }
        try {
            startActivity(chat ?: packageManager.getLaunchIntentForPackage(packageName))
        } catch (e: Exception) {
            packageManager.getLaunchIntentForPackage(packageName)?.let { startActivity(it) }
        }
    }

    private fun dip(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun glass(oval: Boolean): android.graphics.drawable.GradientDrawable {
        val shape = android.graphics.drawable.GradientDrawable()
        if (oval) shape.shape = android.graphics.drawable.GradientDrawable.OVAL else shape.cornerRadius = dip(18).toFloat()
        shape.setColor(0x33909090)
        shape.setStroke(dip(1), 0x66FFFFFF)
        return shape
    }

    private fun styleViewPage() {
        val person = contact ?: return
        if (binding.contactToolbar.tag != "ios") {
            binding.contactToolbar.tag = "ios"
            binding.contactToolbar.setNavigationIcon(org.fossify.contacts.R.drawable.ios_back)
            val edit = android.widget.TextView(this)
            edit.id = android.view.View.generateViewId()
            edit.text = "Edit"
            edit.textSize = 16f
            edit.gravity = android.view.Gravity.CENTER
            edit.setTextColor(getProperTextColor())
            edit.background = glass(false)
            edit.setOnClickListener { launchEditContact(contact!!, false) }
            binding.contactToolbar.addView(
                edit, androidx.appcompat.widget.Toolbar.LayoutParams(dip(64), dip(36), android.view.Gravity.END)
            )
            binding.contactName.textSize = 32f
            binding.contactName.setTypeface(binding.contactName.typeface, android.graphics.Typeface.BOLD)
            addBottomRows()
        }

        // Edit is at the top now, and the favourite is in the list
        if (binding.contactActionEdit.visibility != android.view.View.GONE) binding.contactActionEdit.visibility = android.view.View.GONE
        if (binding.contactToggleFavorite.visibility != android.view.View.GONE) {
            binding.contactToggleFavorite.visibility = android.view.View.GONE
        }
        val favorite = binding.contactBottomActions.findViewWithTag<android.widget.TextView>("favorite")
        val label = if (binding.contactToggleFavorite.tag == 1) "Remove from Favorites" else "Add to Favorites"
        if (favorite != null && favorite.text.toString() != label) favorite.text = label

        styleRoundButtons(person.phoneNumbers.isNotEmpty(), person.emails.isNotEmpty())
    }

    private val locationPermission = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted.values.any { it }) shareMyLocation() else note("Location permission is needed to share it")
    }

    private fun note(text: String) =
        android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_LONG).show()

    private fun askForLocation() {
        if (contact?.phoneNumbers.isNullOrEmpty()) return
        val wanted = arrayOf(
            android.Manifest.permission.ACCESS_FINE_LOCATION,
            android.Manifest.permission.ACCESS_COARSE_LOCATION
        )
        val allowed = wanted.any { checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (allowed) shareMyLocation() else locationPermission.launch(wanted)
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun shareMyLocation() {
        val manager = getSystemService(android.content.Context.LOCATION_SERVICE) as android.location.LocationManager
        val fine = checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        val choices = mutableListOf<String>()
        if (android.os.Build.VERSION.SDK_INT >= 31) choices.add("fused")
        choices.add(android.location.LocationManager.NETWORK_PROVIDER)
        if (fine) choices.add(android.location.LocationManager.GPS_PROVIDER)
        val provider = choices.firstOrNull { it in manager.allProviders && manager.isProviderEnabled(it) }
        if (provider == null) {
            note("Turn on Location on your phone first")
            return
        }

        note("Getting your location…")
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            manager.getCurrentLocation(provider, null, mainExecutor) { sendLocation(it) }
        } else {
            sendLocation(manager.getLastKnownLocation(provider))
        }
    }

    private fun sendLocation(location: android.location.Location?) {
        if (isFinishing || isDestroyed) return
        val numbers = contact?.phoneNumbers ?: return
        val number = (numbers.firstOrNull { it.isPrimary } ?: numbers.firstOrNull())?.value ?: return
        if (location == null) {
            note("Could not get your location. Try again outdoors")
            return
        }

        val link = "https://maps.google.com/?q=${location.latitude},${location.longitude}"
        val message = android.content.Intent(
            android.content.Intent.ACTION_SENDTO, android.net.Uri.fromParts("smsto", number, null)
        )
        message.putExtra("sms_body", "My location: $link")
        try {
            startActivity(message)
        } catch (e: android.content.ActivityNotFoundException) {
            note("No messaging app found")
        }
    }

    private fun askToBlock() {
        val numbers = contact?.phoneNumbers?.map { it.value }?.toTypedArray() ?: return
        if (numbers.isEmpty()) return
        val request = android.content.Intent()
        request.setClassName("org.fossify.phone", "org.fossify.phone.activities.BlockNumbersActivity")
        request.putExtra("numbers", numbers)
        try {
            startActivity(request)
        } catch (e: android.content.ActivityNotFoundException) {
            note("Install the updated Phone app to block numbers")
        }
    }

    private fun addBottomRows() {
        fun row(text: String): android.widget.TextView {
            val view = android.widget.TextView(this)
            view.text = text
            view.textSize = 17f
            view.setTextColor(getProperTextColor())
            view.setBackgroundResource(org.fossify.contacts.R.drawable.ios_field)
            view.setPadding(0, dip(15), 0, dip(15))
            return view
        }

        val message = row("Send Message")
        message.tag = "message"
        message.setOnClickListener { if (!contact?.phoneNumbers.isNullOrEmpty()) trySendSMS() }
        binding.contactBottomActions.addView(message, 0)

        val favorite = row("Add to Favorites")
        favorite.tag = "favorite"
        favorite.setOnClickListener {
            binding.contactToggleFavorite.performClick()
            favorite.postDelayed({ styleViewPage() }, 100)
        }
        val afterShare = binding.contactBottomActions.indexOfChild(binding.contactActionShare) + 1
        binding.contactBottomActions.addView(favorite, afterShare)

        val location = row("Share My Location")
        location.tag = "location"

        val block = row("Block Contact")
        block.tag = "block"
        block.setTextColor(android.graphics.Color.rgb(255, 59, 48))
        block.setOnClickListener { askToBlock() }
        binding.contactBottomActions.addView(block)
        location.setOnClickListener { askForLocation() }
        binding.contactBottomActions.addView(location, afterShare + 1)
    }

    // Round see-through buttons, faded when there is no number or email
    private fun styleRoundButtons(hasPhone: Boolean, hasEmail: Boolean) {
        val holder = binding.contactActionsHolder
        val message = binding.contactBottomActions.findViewWithTag<android.view.View>("message")
        if (message != null && message.alpha != (if (hasPhone) 1f else 0.35f)) message.alpha = if (hasPhone) 1f else 0.35f
        val location = binding.contactBottomActions.findViewWithTag<android.view.View>("location")
        if (location != null && location.alpha != (if (hasPhone) 1f else 0.35f)) location.alpha = if (hasPhone) 1f else 0.35f
        val block = binding.contactBottomActions.findViewWithTag<android.view.View>("block")
        if (block != null && block.alpha != (if (hasPhone) 1f else 0.35f)) block.alpha = if (hasPhone) 1f else 0.35f
        val size = if (holder.childCount > 5) dip(46) else dip(56)

        for (i in 0 until holder.childCount) {
            val column = holder.getChildAt(i) as? android.widget.LinearLayout ?: continue
            val icon = column.getChildAt(0) as? android.widget.ImageView ?: continue
            val usable = when (icon.id) {
                org.fossify.contacts.R.id.contact_send_sms, org.fossify.contacts.R.id.contact_start_call -> hasPhone
                org.fossify.contacts.R.id.contact_send_email -> hasEmail
                else -> true
            }
            if (column.visibility != android.view.View.VISIBLE) column.visibility = android.view.View.VISIBLE
            if (icon.visibility != android.view.View.VISIBLE) icon.visibility = android.view.View.VISIBLE
            if (icon.isEnabled != usable) icon.isEnabled = usable
            val alpha = if (usable) 1f else 0.35f
            if (column.alpha != alpha) column.alpha = alpha

            if (icon.tag != "round$size") {
                icon.tag = "round$size"
                column.background = null
                icon.background = glass(true)
                val padding = size / 4
                icon.setPadding(padding, padding, padding, padding)
                icon.layoutParams = android.widget.LinearLayout.LayoutParams(size, size)
                column.layoutParams = column.layoutParams.apply { height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT }
            }
        }
    }

    private fun addButtonLabels() {
        listOf(
            binding.contactSendSms to "Message",
            binding.contactStartCall to "Call",
            binding.contactSendEmail to "Mail"
        ).forEach { (button, text) ->
            val holder = binding.contactActionsHolder
            if (button.parent === holder) {
                val density = resources.displayMetrics.density
                fun dp(value: Int) = (value * density).toInt()
                val index = holder.indexOfChild(button)
                holder.removeView(button)
                val column = android.widget.LinearLayout(this)
                column.orientation = android.widget.LinearLayout.VERTICAL
                column.gravity = android.view.Gravity.CENTER
                column.setBackgroundResource(org.fossify.contacts.R.drawable.ios_card)
                button.background = null
                button.setPadding(0, 0, 0, 0)
                column.addView(button, android.widget.LinearLayout.LayoutParams(dp(28), dp(28)))
                val label = android.widget.TextView(this)
                label.text = text
                label.textSize = 12f
                label.setTextColor(getProperTextColor())
                label.gravity = android.view.Gravity.CENTER
                column.addView(label)
                val params = android.widget.LinearLayout.LayoutParams(dp(64), dp(60))
                params.marginStart = dp(3)
                params.marginEnd = dp(3)
                holder.addView(column, index, params)
            }
            (button.parent as android.view.View).visibility = button.visibility
        }
    }

    private fun tintFromPhoto() {
        val light = androidx.core.graphics.ColorUtils.calculateLuminance(getProperBackgroundColor()) > 0.5
        val colors = if (light) intArrayOf(0xFFE9E2F3.toInt(), 0xFFD4E6EE.toInt(), 0xFFCFC6E6.toInt())
        else intArrayOf(0xFF3A3552.toInt(), 0xFF22344A.toInt(), 0xFF171126.toInt())
        binding.contactWrapper.background = null
        binding.contactScrollview.background = null
        (binding.contactScrollview.parent as android.view.View).background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, colors
        )
    }

    private fun setupViewContact() {
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        setupFavorite()
        setupNames()

        ContactsHelper(this).getContactSources {
            contactSources = it
            runOnUiThread {
                setupContactDetails()
            }
        }

        initializeDuplicateContacts {
            duplicateInitialized = true
            setupContactDetails()
        }
    }

    private fun setupContactDetails() {
        if (isFinishing || isDestroyed || contact == null) {
            return
        }

        setupPhoneNumbers()
        setupEmails()
        setupAddresses()
        setupIMs()
        setupEvents()
        setupWebsites()
        setupGroups()
        setupContactSources()
        setupNotes()
        setupRingtone()
        setupOrganization()
        updateTextColors(binding.contactScrollview)
        addSocialButtons()
    }

    private fun launchEditContact(contact: Contact, editExactContact: Boolean) {
        wasEditLaunched = true
        duplicateInitialized = false
        if (editExactContact) {
            editContact(contact)
        } else {
            editContact(contact, config.mergeDuplicateContacts)
        }
    }

    private fun openWith() {
        if (contact != null) {
            val uri = getContactPublicUri(contact!!)
            launchViewContactIntent(uri)
        }
    }

    private fun setupFavorite() {
        binding.contactToggleFavorite.apply {
            beVisible()
            tag = contact!!.starred
            setImageDrawable(getStarDrawable(tag == 1))

            setOnClickListener {
                val newIsStarred = if (tag == 1) 0 else 1
                ensureBackgroundThread {
                    val contacts = arrayListOf(contact!!)
                    if (newIsStarred == 1) {
                        ContactsHelper(context).addFavorites(contacts)
                    } else {
                        ContactsHelper(context).removeFavorites(contacts)
                    }
                }
                contact!!.starred = newIsStarred
                tag = contact!!.starred
                setImageDrawable(getStarDrawable(tag == 1))
            }

            setOnLongClickListener { toast(R.string.toggle_favorite); true; }
        }
    }

    private fun setupNames() {
        var displayName = contact!!.getNameToDisplay()
        if (contact!!.nickname.isNotEmpty()) {
            displayName += " (${contact!!.nickname})"
        }

        val showNameFields = showFields and SHOW_PREFIX_FIELD != 0 || showFields and SHOW_FIRST_NAME_FIELD != 0 || showFields and SHOW_MIDDLE_NAME_FIELD != 0 ||
            showFields and SHOW_SURNAME_FIELD != 0 || showFields and SHOW_SUFFIX_FIELD != 0

        binding.contactName.text = displayName
        binding.contactName.copyOnLongClick(displayName)
        binding.contactName.beVisibleIf(displayName.isNotEmpty() && !contact!!.isABusinessContact() && showNameFields)
        binding.contactNameImage.beInvisibleIf(binding.contactName.isGone())
    }

    private fun setupPhoneNumbers() {
        var phoneNumbers = contact!!.phoneNumbers.toMutableSet() as LinkedHashSet<PhoneNumber>

        if (mergeDuplicate) {
            duplicateContacts.forEach {
                phoneNumbers.addAll(it.phoneNumbers)
            }
        }

        if (duplicateInitialized) {
            val contactDefaultsNumbers = contact!!.phoneNumbers.filter { it.isPrimary }
            val duplicateContactsDefaultNumbers = duplicateContacts.flatMap { it.phoneNumbers }.filter { it.isPrimary }
            val defaultNumbers = (contactDefaultsNumbers + duplicateContactsDefaultNumbers).toSet()

            if (defaultNumbers.size > 1 && defaultNumbers.distinctBy { it.normalizedNumber }.size > 1) {
                phoneNumbers.forEach { it.isPrimary = false }
            } else if (defaultNumbers.size == 1) {
                if (mergeDuplicate) {
                    val defaultNumber = defaultNumbers.first()
                    val candidate = phoneNumbers.find { it.normalizedNumber == defaultNumber.normalizedNumber && !it.isPrimary }
                    candidate?.isPrimary = true
                } else {
                    duplicateContactsDefaultNumbers.forEach { defaultNumber ->
                        val candidate = phoneNumbers.find { it.normalizedNumber == defaultNumber.normalizedNumber && !it.isPrimary }
                        candidate?.isPrimary = true
                    }
                }
            }
        }

        phoneNumbers = phoneNumbers.distinctBy {
            if (it.normalizedNumber.length >= COMPARABLE_PHONE_NUMBER_LENGTH) {
                it.normalizedNumber.substring(it.normalizedNumber.length - COMPARABLE_PHONE_NUMBER_LENGTH)
            } else {
                it.normalizedNumber
            }
        }.toMutableSet() as LinkedHashSet<PhoneNumber>

        phoneNumbers = phoneNumbers.sortedBy { it.type }.toMutableSet() as LinkedHashSet<PhoneNumber>
        fullContact!!.phoneNumbers = phoneNumbers.toMutableList() as ArrayList<PhoneNumber>
        binding.contactNumbersHolder.removeAllViews()

        if (phoneNumbers.isNotEmpty() && showFields and SHOW_PHONE_NUMBERS_FIELD != 0) {
            phoneNumbers.forEach { phoneNumber ->
                ItemViewPhoneNumberBinding.inflate(layoutInflater, binding.contactNumbersHolder, false).apply {
                    binding.contactNumbersHolder.addView(root)
                    if (config.formatPhoneNumbers) {
                        contactNumber.text = phoneNumber.value.formatPhoneNumber()
                    } else {
                        contactNumber.text = phoneNumber.value
                    }
                    contactNumberType.text = getPhoneNumberTypeText(phoneNumber.type, phoneNumber.label)
                    root.copyOnLongClick(phoneNumber.value)

                    root.setOnClickListener {
                        if (config.showCallConfirmation) {
                            CallConfirmationDialog(this@ViewContactActivity, phoneNumber.value) {
                                startCallIntent(phoneNumber.value)
                            }
                        } else {
                            startCallIntent(phoneNumber.value)
                        }
                    }

                    defaultToggleIcon.isVisible = phoneNumber.isPrimary
                    defaultToggleIcon.applyColorFilter(getProperTextColor())
                }
            }
            binding.contactNumbersImage.beVisible()
            binding.contactNumbersHolder.beVisible()
        } else {
            binding.contactNumbersImage.beGone()
            binding.contactNumbersHolder.beGone()
        }

        // make sure the Call and SMS buttons are visible if any phone number is shown
        if (phoneNumbers.isNotEmpty()) {
            binding.contactSendSms.beVisible()
            binding.contactStartCall.beVisible()
        }
    }

    // a contact cannot have different emails per contact source. Such contacts are handled as separate ones, not duplicates of each other
    private fun setupEmails() {
        binding.contactEmailsHolder.removeAllViews()
        val emails = contact!!.emails
        if (emails.isNotEmpty() && showFields and SHOW_EMAILS_FIELD != 0) {
            emails.forEach {
                ItemViewEmailBinding.inflate(layoutInflater, binding.contactEmailsHolder, false).apply {
                    val email = it
                    binding.contactEmailsHolder.addView(root)
                    contactEmail.text = email.value
                    contactEmailType.text = getEmailTypeText(email.type, email.label)
                    root.copyOnLongClick(email.value)

                    root.setOnClickListener {
                        sendEmailIntent(email.value)
                    }
                }
            }
            binding.contactEmailsImage.beVisible()
            binding.contactEmailsHolder.beVisible()
        } else {
            binding.contactEmailsImage.beGone()
            binding.contactEmailsHolder.beGone()
        }
    }

    private fun setupAddresses() {
        var addresses = contact!!.addresses.toMutableSet() as LinkedHashSet<Address>

        if (mergeDuplicate) {
            duplicateContacts.forEach {
                addresses.addAll(it.addresses)
            }
        }

        addresses = addresses.sortedBy { it.type }.toMutableSet() as LinkedHashSet<Address>
        fullContact!!.addresses = addresses.toMutableList() as ArrayList<Address>
        binding.contactAddressesHolder.removeAllViews()

        if (addresses.isNotEmpty() && showFields and SHOW_ADDRESSES_FIELD != 0) {
            addresses.forEach {
                ItemViewAddressBinding.inflate(layoutInflater, binding.contactAddressesHolder, false).apply {
                    val address = it
                    binding.contactAddressesHolder.addView(root)
                    contactAddress.text = address.value
                    contactAddressType.text = getAddressTypeText(address.type, address.label)
                    root.copyOnLongClick(address.value)

                    root.setOnClickListener {
                        sendAddressIntent(address.value)
                    }
                }
            }
            binding.contactAddressesImage.beVisible()
            binding.contactAddressesHolder.beVisible()
        } else {
            binding.contactAddressesImage.beGone()
            binding.contactAddressesHolder.beGone()
        }
    }

    private fun setupIMs() {
        var IMs = contact!!.IMs.toMutableSet() as LinkedHashSet<IM>

        if (mergeDuplicate) {
            duplicateContacts.forEach {
                IMs.addAll(it.IMs)
            }
        }

        IMs = IMs.sortedBy { it.type }.toMutableSet() as LinkedHashSet<IM>
        fullContact!!.IMs = IMs.toMutableList() as ArrayList<IM>
        binding.contactImsHolder.removeAllViews()

        if (IMs.isNotEmpty() && showFields and SHOW_IMS_FIELD != 0) {
            IMs.forEach {
                ItemViewImBinding.inflate(layoutInflater, binding.contactImsHolder, false).apply {
                    val IM = it
                    binding.contactImsHolder.addView(root)
                    contactIm.text = IM.value
                    contactImType.text = getIMTypeText(IM.type, IM.label)
                    root.copyOnLongClick(IM.value)
                }
            }
            binding.contactImsImage.beVisible()
            binding.contactImsHolder.beVisible()
        } else {
            binding.contactImsImage.beGone()
            binding.contactImsHolder.beGone()
        }
    }

    private fun setupEvents() {
        var events = contact!!.events.toMutableSet() as LinkedHashSet<Event>

        if (mergeDuplicate) {
            duplicateContacts.forEach {
                events.addAll(it.events)
            }
        }

        events = events.sortedBy { it.type }.toMutableSet() as LinkedHashSet<Event>
        fullContact!!.events = events.toMutableList() as ArrayList<Event>
        binding.contactEventsHolder.removeAllViews()

        if (events.isNotEmpty() && showFields and SHOW_EVENTS_FIELD != 0) {
            events.forEach {
                ItemViewEventBinding.inflate(layoutInflater, binding.contactEventsHolder, false).apply {
                    binding.contactEventsHolder.addView(root)
                    it.value.getDateTimeFromDateString(true, contactEvent)
                    contactEventType.setText(getEventTextId(it.type))
                    root.copyOnLongClick(it.value)
                }
            }
            binding.contactEventsImage.beVisible()
            binding.contactEventsHolder.beVisible()
        } else {
            binding.contactEventsImage.beGone()
            binding.contactEventsHolder.beGone()
        }
    }

    private fun setupWebsites() {
        var websites = contact!!.websites.toMutableSet() as LinkedHashSet<String>

        if (mergeDuplicate) {
            duplicateContacts.forEach {
                websites.addAll(it.websites)
            }
        }

        websites = websites.sorted().toMutableSet() as LinkedHashSet<String>
        fullContact!!.websites = websites.toMutableList() as ArrayList<String>
        binding.contactWebsitesHolder.removeAllViews()

        if (websites.isNotEmpty() && showFields and SHOW_WEBSITES_FIELD != 0) {
            websites.forEach {
                val url = it
                ItemWebsiteBinding.inflate(layoutInflater, binding.contactWebsitesHolder, false).apply {
                    binding.contactWebsitesHolder.addView(root)
                    contactWebsite.text = url
                    root.copyOnLongClick(url)

                    root.setOnClickListener {
                        openWebsiteIntent(url)
                    }
                }
            }
            binding.contactWebsitesImage.beVisible()
            binding.contactWebsitesHolder.beVisible()
        } else {
            binding.contactWebsitesImage.beGone()
            binding.contactWebsitesHolder.beGone()
        }
    }

    private fun setupGroups() {
        var groups = contact!!.groups.toMutableSet() as LinkedHashSet<Group>

        if (mergeDuplicate) {
            duplicateContacts.forEach {
                groups.addAll(it.groups)
            }
        }

        groups = groups.sortedBy { it.title }.toMutableSet() as LinkedHashSet<Group>
        fullContact!!.groups = groups.toMutableList() as ArrayList<Group>
        binding.contactGroupsHolder.removeAllViews()

        if (groups.isNotEmpty() && showFields and SHOW_GROUPS_FIELD != 0) {
            groups.forEach {
                ItemViewGroupBinding.inflate(layoutInflater, binding.contactGroupsHolder, false).apply {
                    val group = it
                    binding.contactGroupsHolder.addView(root)
                    contactGroup.text = group.title
                    root.copyOnLongClick(group.title)
                }
            }
            binding.contactGroupsImage.beVisible()
            binding.contactGroupsHolder.beVisible()
        } else {
            binding.contactGroupsImage.beGone()
            binding.contactGroupsHolder.beGone()
        }
    }

    private fun setupContactSources() {
        binding.contactSourcesHolder.removeAllViews()
        if (showFields and SHOW_CONTACT_SOURCE_FIELD != 0) {
            var sources = HashMap<Contact, String>()
            sources[contact!!] = getPublicContactSourceSync(contact!!.source, contactSources)

            if (mergeDuplicate) {
                duplicateContacts.forEach {
                    sources[it] = getPublicContactSourceSync(it.source, contactSources)
                }
            }

            if (sources.size > 1) {
                sources = sources.toList().sortedBy { (key, value) -> value.lowercase(Locale.getDefault()) }.toMap() as LinkedHashMap<Contact, String>
            }

            for ((key, value) in sources) {
                ItemViewContactSourceBinding.inflate(layoutInflater, binding.contactSourcesHolder, false).apply {
                    contactSource.text = if (value == "") getString(R.string.phone_storage) else value
                    contactSource.copyOnLongClick(value)
                    binding.contactSourcesHolder.addView(root)

                    contactSource.setOnClickListener {
                        launchEditContact(key, true)
                    }

                    if (value.lowercase(Locale.getDefault()) == WHATSAPP) {
                        contactSourceImage.setImageDrawable(getPackageDrawable(WHATSAPP_PACKAGE))
                        contactSourceImage.beVisible()
                        contactSourceImage.setOnClickListener {
                            showSocialActions(key.id)
                        }
                    }

                    if (value.lowercase(Locale.getDefault()) == SIGNAL) {
                        contactSourceImage.setImageDrawable(getPackageDrawable(SIGNAL_PACKAGE))
                        contactSourceImage.beVisible()
                        contactSourceImage.setOnClickListener {
                            showSocialActions(key.id)
                        }
                    }

                    if (value.lowercase(Locale.getDefault()) == VIBER) {
                        contactSourceImage.setImageDrawable(getPackageDrawable(VIBER_PACKAGE))
                        contactSourceImage.beVisible()
                        contactSourceImage.setOnClickListener {
                            showSocialActions(key.id)
                        }
                    }

                    if (value.lowercase(Locale.getDefault()) == TELEGRAM) {
                        contactSourceImage.setImageDrawable(getPackageDrawable(TELEGRAM_PACKAGE))
                        contactSourceImage.beVisible()
                        contactSourceImage.setOnClickListener {
                            showSocialActions(key.id)
                        }
                    }

                    if (value.lowercase(Locale.getDefault()) == THREEMA) {
                        contactSourceImage.setImageDrawable(getPackageDrawable(THREEMA_PACKAGE))
                        contactSourceImage.beVisible()
                        contactSourceImage.setOnClickListener {
                            showSocialActions(key.id)
                        }
                    }
                }
            }

            binding.contactSourceImage.beVisible()
            binding.contactSourcesHolder.beVisible()
        } else {
            binding.contactSourceImage.beGone()
            binding.contactSourcesHolder.beGone()
        }
    }

    private fun setupNotes() {
        val notes = contact!!.notes
        if (notes.isNotEmpty() && showFields and SHOW_NOTES_FIELD != 0) {
            binding.contactNotes.text = notes
            binding.contactNotesImage.beVisible()
            binding.contactNotes.beVisible()
            binding.contactNotes.copyOnLongClick(notes)
        } else {
            binding.contactNotesImage.beGone()
            binding.contactNotes.beGone()
        }
    }

    private fun setupRingtone() {
        if (showFields and SHOW_RINGTONE_FIELD != 0) {
            binding.contactRingtoneImage.beVisible()
            binding.contactRingtone.beVisible()

            val ringtone = contact!!.ringtone
            if (ringtone?.isEmpty() == true) {
                binding.contactRingtone.text = getString(org.fossify.commons.R.string.no_sound)
            } else if (ringtone?.isNotEmpty() == true && ringtone != getDefaultRingtoneUri().toString()) {
                if (ringtone == SILENT) {
                    binding.contactRingtone.text = getString(org.fossify.commons.R.string.no_sound)
                } else {
                    systemRingtoneSelected(Uri.parse(ringtone))
                }
            } else {
                binding.contactRingtoneImage.beGone()
                binding.contactRingtone.beGone()
                return
            }

            binding.contactRingtone.copyOnLongClick(binding.contactRingtone.text.toString())

            binding.contactRingtone.setOnClickListener {
                val ringtonePickerIntent = getRingtonePickerIntent()
                try {
                    startActivityForResult(ringtonePickerIntent, INTENT_SELECT_RINGTONE)
                } catch (e: Exception) {
                    val currentRingtone = contact!!.ringtone ?: getDefaultAlarmSound(RingtoneManager.TYPE_RINGTONE).uri
                    SelectAlarmSoundDialog(this@ViewContactActivity,
                        currentRingtone,
                        AudioManager.STREAM_RING,
                        PICK_RINGTONE_INTENT_ID,
                        RingtoneManager.TYPE_RINGTONE,
                        true,
                        onAlarmPicked = {
                            binding.contactRingtone.text = it?.title
                            ringtoneUpdated(it?.uri)
                        },
                        onAlarmSoundDeleted = {}
                    )
                }
            }
        } else {
            binding.contactRingtoneImage.beGone()
            binding.contactRingtone.beGone()
        }
    }

    private fun setupOrganization() {
        val organization = contact!!.organization
        if (organization.isNotEmpty() && showFields and SHOW_ORGANIZATION_FIELD != 0) {
            binding.contactOrganizationCompany.text = organization.company
            binding.contactOrganizationJobPosition.text = organization.jobPosition
            binding.contactOrganizationImage.beGoneIf(organization.isEmpty())
            binding.contactOrganizationCompany.beGoneIf(organization.company.isEmpty())
            binding.contactOrganizationJobPosition.beGoneIf(organization.jobPosition.isEmpty())
            binding.contactOrganizationCompany.copyOnLongClick(binding.contactOrganizationCompany.value)
            binding.contactOrganizationJobPosition.copyOnLongClick(binding.contactOrganizationJobPosition.value)

            if (organization.company.isEmpty() && organization.jobPosition.isNotEmpty()) {
                (binding.contactOrganizationImage.layoutParams as RelativeLayout.LayoutParams).addRule(
                    RelativeLayout.ALIGN_TOP,
                    binding.contactOrganizationJobPosition.id
                )
            }
        } else {
            binding.contactOrganizationImage.beGone()
            binding.contactOrganizationCompany.beGone()
            binding.contactOrganizationJobPosition.beGone()
        }
    }

    private fun showSocialActions(contactId: Int) {
        ensureBackgroundThread {
            val actions = getSocialActions(contactId)
            runOnUiThread {
                if (!isDestroyed && !isFinishing) {
                    ChooseSocialDialog(this@ViewContactActivity, actions) { action ->
                        Intent(Intent.ACTION_VIEW).apply {
                            val uri = ContentUris.withAppendedId(ContactsContract.Data.CONTENT_URI, action.dataId)
                            setDataAndType(uri, action.mimetype)
                            flags = Intent.FLAG_ACTIVITY_CLEAR_TASK
                            try {
                                startActivity(this)
                            } catch (e: SecurityException) {
                                handlePermission(PERMISSION_CALL_PHONE) { success ->
                                    if (success) {
                                        startActivity(this)
                                    } else {
                                        toast(org.fossify.commons.R.string.no_phone_call_permission)
                                    }
                                }
                            } catch (e: ActivityNotFoundException) {
                                toast(org.fossify.commons.R.string.no_app_found)
                            } catch (e: Exception) {
                                showErrorToast(e)
                            }
                        }
                    }
                }
            }
        }
    }

    override fun customRingtoneSelected(ringtonePath: String) {
        binding.contactRingtone.text = ringtonePath.getFilenameFromPath()
        ringtoneUpdated(ringtonePath)
    }

    override fun systemRingtoneSelected(uri: Uri?) {
        val contactRingtone = RingtoneManager.getRingtone(this, uri)
        binding.contactRingtone.text = contactRingtone.getTitle(this)
        ringtoneUpdated(uri?.toString() ?: "")
    }

    private fun ringtoneUpdated(path: String?) {
        contact!!.ringtone = path

        ensureBackgroundThread {
            if (contact!!.isPrivate()) {
                LocalContactsHelper(this).updateRingtone(contact!!.contactId, path ?: "")
            } else {
                ContactsHelper(this).updateRingtone(contact!!.contactId.toString(), path ?: "")
            }
        }
    }

    private fun initializeDuplicateContacts(callback: () -> Unit) {
        getDuplicateContacts(contact!!, false) {
            duplicateContacts = it
            runOnUiThread {
                callback()
            }
        }
    }

    private fun deleteContactWithMergeLogic() {
        val addition = if (binding.contactSourcesHolder.childCount > 1 && mergeDuplicate) {
            "\n\n${getString(R.string.delete_from_all_sources)}"
        } else {
            ""
        }

        val message = "${getString(org.fossify.commons.R.string.proceed_with_deletion)}$addition"
        ConfirmationDialog(this, message) {
            if (contact != null) {
                ContactsHelper(this).deleteContact(contact!!, mergeDuplicate) {
                    finish()
                }
            }
        }
    }

    private fun getStarDrawable(on: Boolean) =
        resources.getDrawable(if (on) org.fossify.commons.R.drawable.ic_star_vector else org.fossify.commons.R.drawable.ic_star_outline_vector)

    private fun hideBigContactPhoto() {
        binding.contactPhotoBig.animate().alpha(0f).withEndAction { binding.contactPhotoBig.beGone() }.start()
    }

    private fun View.copyOnLongClick(value: String) {
        setOnLongClickListener {
            copyToClipboard(value)
            true
        }
    }
}
