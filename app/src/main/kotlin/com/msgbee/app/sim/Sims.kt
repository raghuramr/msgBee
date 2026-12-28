package com.msgbee.app.sim

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager

/** One SIM the phone can send on. */
data class Sim(
    val subscriptionId: Int,
    /** Carrier label, e.g. "Airtel". May be blank if the phone won't share it. */
    val carrier: String,
    /** The SIM slot, 1-based for the user. */
    val slot: Int,
    /** User-visible name they gave it ("Work") if any, else the carrier. */
    val displayName: String,
    /** Last four digits of the number, if the SIM shared it. */
    val numberTail: String?,
) {
    val label: String = buildString {
        append("SIM ").append(slot)
        if (displayName.isNotBlank()) append(" · ").append(displayName)
        numberTail?.let { append(" · ••").append(it) }
    }
}

object Sims {
    /** The default means "ask each time", or the only one if there is only one. */
    const val ASK = -2

    @SuppressLint("MissingPermission") // guarded below
    fun active(context: Context): List<Sim> {
        if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val manager = context.getSystemService(SubscriptionManager::class.java) ?: return emptyList()
        return runCatching { manager.activeSubscriptionInfoList.orEmpty() }.getOrDefault(emptyList())
            .map(::toSim).sortedBy { it.slot }
    }

    private fun toSim(info: SubscriptionInfo): Sim {
        val number = info.number.orEmpty().filter(Char::isDigit)
        return Sim(
            subscriptionId = info.subscriptionId,
            carrier = info.carrierName?.toString().orEmpty(),
            slot = info.simSlotIndex + 1,
            displayName = info.displayName?.toString().orEmpty().takeIf { it != info.carrierName?.toString() }.orEmpty(),
            numberTail = number.takeLast(4).takeIf { number.length >= 4 },
        )
    }

    fun byId(context: Context, subscriptionId: Int): Sim? = active(context).firstOrNull { it.subscriptionId == subscriptionId }
}
