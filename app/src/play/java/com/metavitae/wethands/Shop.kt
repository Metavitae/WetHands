package com.metavitae.wethands

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams

/**
 * The one payment, "Full Handloft", through Google Play. Handloft talks only to the Play Store app on the phone (which
 * handles the card and the internet), so this app still has no internet permission. The product must exist in the Play
 * Console with exactly the id [PRODUCT].
 */
object Shop {
    const val PRODUCT = "full_handloft"
    /** The price as Google writes it for this person's country; null until Google Play answers. */
    @Volatile var price: String? = null; private set
    /** Paid in cash at a shop or still being checked: Google has not confirmed the money yet. */
    @Volatile var pending = false; private set
    @Volatile private var details: ProductDetails? = null
    @Volatile private var connecting = false
    private var client: BillingClient? = null

    /** The price, and whether this person owns it (new phone, refund, a cash payment that arrived). Safe to call often. */
    @Synchronized fun refresh(c: Context) {
        val app = c.applicationContext
        val b = client ?: BillingClient.newBuilder(app)
            .setListener { r, list -> if (r.responseCode == BillingResponseCode.OK) list?.forEach { take(app, it) }
                           else if (r.responseCode == BillingResponseCode.ITEM_ALREADY_OWNED) ask(app) }
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            .enableAutoServiceReconnection()
            .build().also { client = it }
        if (b.isReady) { ask(app); return }
        if (connecting) return
        connecting = true
        b.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(r: BillingResult) { connecting = false; if (r.responseCode == BillingResponseCode.OK) ask(app) }
            override fun onBillingServiceDisconnected() { connecting = false }
        })
    }

    private fun ask(app: Context) {
        val b = client ?: return
        if (details == null) b.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder().setProductList(listOf(
            QueryProductDetailsParams.Product.newBuilder().setProductId(PRODUCT).setProductType(BillingClient.ProductType.INAPP).build())).build()) { r, found ->
            if (r.responseCode == BillingResponseCode.OK) found.productDetailsList.firstOrNull()?.let {
                details = it; price = it.oneTimePurchaseOfferDetails?.formattedPrice }
        }
        b.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()) { r, list ->
            if (r.responseCode != BillingResponseCode.OK) return@queryPurchasesAsync   // no answer: keep what we knew (offline stays full)
            val mine = list.filter { PRODUCT in it.products }
            if (mine.isEmpty()) { pending = false; Full.setBought(app, false) } else mine.forEach { take(app, it) }
        }
    }

    private fun take(app: Context, p: Purchase) {
        if (PRODUCT !in p.products) return
        pending = p.purchaseState == Purchase.PurchaseState.PENDING
        if (p.purchaseState != Purchase.PurchaseState.PURCHASED) { Full.setBought(app, false); return }
        Full.setBought(app, true)
        // Google gives the money back after 3 days unless the app says it delivered
        if (!p.isAcknowledged) client?.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(p.purchaseToken).build()) { }
    }

    /** Google's own payment sheet over [a]; without an answer from Google yet, it only asks again. */
    fun buy(a: Activity) {
        val d = details; val b = client
        if (d == null || b == null || !b.isReady) { refresh(a); return }
        val one = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(d)
        d.oneTimePurchaseOfferDetails?.offerToken?.takeIf { it.isNotEmpty() }?.let { one.setOfferToken(it) }
        b.launchBillingFlow(a, BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(one.build())).build())
    }
}
