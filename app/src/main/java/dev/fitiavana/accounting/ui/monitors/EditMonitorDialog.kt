package dev.fitiavana.accounting.ui.monitors

import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import dev.fitiavana.accounting.R
import dev.fitiavana.accounting.features.monitors.Monitor
import dev.fitiavana.accounting.network.evm.Erc20Codec
import dev.fitiavana.accounting.network.p2p.P2pSide

/**
 * Dialog to add a monitor, or edit [existing]. A DeFi monitor asks for a contract and a token; a Binance P2P
 * one for Buy or Sell USDT (its condition is fixed by the side and shown, not chosen) and a whole-number price.
 * [onSave] gets what was typed and a callback to call when the save is over: with an error the dialog stays
 * open and shows it on the matching field, with null it closes. The dialog is busy (Save disabled) in
 * between, as saving a DeFi monitor reads the token from the chain.
 */
object EditMonitorDialog {

    fun show(
        context: Context,
        existing: Monitor?,
        onSave: (form: MonitorForm, onDone: (MonitorSaveError?) -> Unit) -> Unit
    ) {
        val content = LayoutInflater.from(context).inflate(R.layout.dialog_edit_monitor, null)
        val fields = Field.values().associateWith { Binding(content, it) }
        val intervalGroup = content.findViewById<RadioGroup>(R.id.group_monitor_interval)
        val typeGroup = content.findViewById<RadioGroup>(R.id.group_monitor_type)
        val sideGroup = content.findViewById<RadioGroup>(R.id.group_monitor_side)
        val defiFields = content.findViewById<View>(R.id.group_monitor_defi_fields)
        val condition = content.findViewById<TextView>(R.id.text_monitor_condition)
        val threshold = fields.getValue(Field.THRESHOLD)
        fun isP2p() = typeGroup.checkedRadioButtonId == R.id.radio_monitor_type_p2p
        fun side() = if (sideGroup.checkedRadioButtonId == R.id.radio_monitor_side_sell) P2pSide.SELL else P2pSide.BUY

        fields.getValue(Field.LABEL).input.setText(existing?.label.orEmpty())
        fields.getValue(Field.HOLDER).input.setText(existing?.holderAddress.orEmpty())
        fields.getValue(Field.TOKEN).input.setText(existing?.tokenAddress ?: Erc20Codec.BASE_USDC)
        fields.getValue(Field.THRESHOLD).input.setText(existing?.threshold ?: "0")
        if (existing?.intervalMinutes == 30) intervalGroup.check(R.id.radio_monitor_30)
        if (existing?.isP2p == true) {
            typeGroup.check(R.id.radio_monitor_type_p2p)
            if (existing.p2pSide == P2pSide.SELL) sideGroup.check(R.id.radio_monitor_side_sell)
        }
        fields.values.forEach { it.clearErrorOnTyping() }
        if (existing != null) {
            // The type is fixed once the monitor exists: its other fields only make sense for that type.
            typeGroup.isEnabled = false
            (0 until typeGroup.childCount).forEach { typeGroup.getChildAt(it).isEnabled = false }
        }

        fun showCondition() {
            condition.setText(if (side() == P2pSide.SELL) R.string.monitor_condition_sell else R.string.monitor_condition_buy)
        }

        fun showType() {
            val p2p = isP2p()
            defiFields.visibility = if (p2p) View.GONE else View.VISIBLE
            sideGroup.visibility = if (p2p) View.VISIBLE else View.GONE
            condition.visibility = if (p2p) View.VISIBLE else View.GONE
            threshold.layout.hint = context.getString(if (p2p) R.string.monitor_field_price_threshold else R.string.monitor_field_threshold)
            threshold.layout.helperText = context.getString(if (p2p) R.string.monitor_price_threshold_helper else R.string.monitor_threshold_helper)
            threshold.input.inputType = InputType.TYPE_CLASS_NUMBER or if (p2p) 0 else InputType.TYPE_NUMBER_FLAG_DECIMAL
            threshold.layout.error = null
            showCondition()
        }
        showType()
        typeGroup.setOnCheckedChangeListener { _, _ ->
            // The DeFi default of 0 means nothing as a price: start the P2P amount empty.
            if (isP2p() && threshold.text() == "0") threshold.input.setText("")
            if (!isP2p() && threshold.text().isBlank()) threshold.input.setText("0")
            showType()
        }
        sideGroup.setOnCheckedChangeListener { _, _ -> showCondition() }

        val dialog = AlertDialog.Builder(context)
            .setTitle(if (existing == null) R.string.dialog_edit_monitor_title_new else R.string.dialog_edit_monitor_title_edit)
            .setView(content)
            .setPositiveButton(R.string.action_save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        // Save keeps the accent colour; Cancel is muted so the primary action stands out.
        // TypedArray is only Closeable from API 31, so recycle it by hand.
        val attrs = context.obtainStyledAttributes(intArrayOf(android.R.attr.textColorSecondary))
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(attrs.getColorStateList(0))
        attrs.recycle()
        val save = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        // Set after show() so a failed save keeps the dialog open instead of dismissing it.
        save.setOnClickListener {
            val form = MonitorForm(
                label = fields.getValue(Field.LABEL).text(),
                holder = if (isP2p()) "" else fields.getValue(Field.HOLDER).text(),
                token = if (isP2p()) "" else fields.getValue(Field.TOKEN).text(),
                threshold = fields.getValue(Field.THRESHOLD).text(),
                intervalMinutes = if (intervalGroup.checkedRadioButtonId == R.id.radio_monitor_30) 30 else 15,
                type = if (isP2p()) Monitor.TYPE_BINANCE_P2P else Monitor.TYPE_DEFI,
                side = if (isP2p()) side() else P2pSide.BUY
            )
            save.isEnabled = false
            onSave(form) { error ->
                save.isEnabled = true
                if (error == null) {
                    dialog.dismiss()
                } else {
                    fields.getValue(error.field()).layout.error = context.getString(error.message(form.isP2p))
                }
            }
        }
    }

    private enum class Field(val layoutId: Int, val inputId: Int) {
        LABEL(R.id.layout_monitor_label, R.id.input_monitor_label),
        HOLDER(R.id.layout_monitor_holder, R.id.input_monitor_holder),
        TOKEN(R.id.layout_monitor_token, R.id.input_monitor_token),
        THRESHOLD(R.id.layout_monitor_threshold, R.id.input_monitor_threshold)
    }

    private class Binding(content: android.view.View, field: Field) {
        val layout: TextInputLayout = content.findViewById(field.layoutId)
        val input: TextInputEditText = content.findViewById(field.inputId)

        fun text() = input.text.toString()

        fun clearErrorOnTyping() {
            input.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    layout.error = null
                }
            })
        }
    }

    /** The field an error is shown on: problems reading the token are shown on the token field. */
    private fun MonitorSaveError.field() = when (this) {
        MonitorSaveError.LABEL -> Field.LABEL
        MonitorSaveError.HOLDER -> Field.HOLDER
        MonitorSaveError.THRESHOLD -> Field.THRESHOLD
        MonitorSaveError.TOKEN, MonitorSaveError.NOT_A_TOKEN, MonitorSaveError.NO_NETWORK, MonitorSaveError.FAILED -> Field.TOKEN
    }

    private fun MonitorSaveError.message(p2p: Boolean) = when (this) {
        MonitorSaveError.LABEL -> R.string.error_monitor_label
        MonitorSaveError.HOLDER -> R.string.error_monitor_holder
        MonitorSaveError.TOKEN -> R.string.error_monitor_token
        MonitorSaveError.THRESHOLD -> if (p2p) R.string.error_monitor_price_threshold else R.string.error_monitor_threshold
        MonitorSaveError.NOT_A_TOKEN -> R.string.error_monitor_not_a_token
        MonitorSaveError.NO_NETWORK -> R.string.error_monitor_no_network
        MonitorSaveError.FAILED -> R.string.error_monitor_failed
    }
}
