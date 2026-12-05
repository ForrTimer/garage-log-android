package com.garagelog.app.data.plus

import android.app.Activity
import android.content.Context
import android.util.Log
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.garagelog.app.BuildConfig
import com.garagelog.app.data.cloud.GarageMembership
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import kotlin.coroutines.resume

/** One way to pay for Plus, as Google Play offers it to this person. */
data class PlusOffer(
    /** "monthly" or "yearly" (the base plan ids in Play Console). */
    val basePlanId: String,
    /** "$4.99", in the person's currency, as Play formats it. */
    val price: String,
    /** True when Play offers this person the 7-day free trial first. */
    val freeTrial: Boolean,
    internal val details: ProductDetails,
    internal val offerToken: String,
)

/** What the Plus screen shows while buying. */
sealed interface BillingStatus {
    data object Idle : BillingStatus
    data object Working : BillingStatus
    data class Failed(val message: String) : BillingStatus
}

/**
 * Buying Garage Log Plus with Google Play Billing (design doc: Play Billing, verified on the
 * server). The purchase is tied to one garage by its obfuscated account id; the app then hands
 * the purchase token to functions/billing.js verifyPurchase, which checks it with Google,
 * acknowledges it and writes the entitlement. The app never grants Plus itself.
 */
class BillingManager(
    context: Context,
    private val membership: StateFlow<GarageMembership>,
    private val idToken: suspend () -> String?,
    private val httpClient: OkHttpClient,
    private val scope: CoroutineScope,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val _offers = MutableStateFlow<List<PlusOffer>>(emptyList())
    val offers: StateFlow<List<PlusOffer>> = _offers.asStateFlow()

    private val _status = MutableStateFlow<BillingStatus>(BillingStatus.Idle)
    val status: StateFlow<BillingStatus> = _status.asStateFlow()

    private val purchasesListener = PurchasesUpdatedListener { result, purchases ->
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> scope.launch { purchases.orEmpty().forEach { verify(it) } }
            BillingClient.BillingResponseCode.USER_CANCELED -> _status.value = BillingStatus.Idle
            else -> _status.value = BillingStatus.Failed(messageFor(result))
        }
    }

    private val client: BillingClient = BillingClient.newBuilder(context.applicationContext)
        .setListener(purchasesListener)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    /** Connects, loads the offers, and re-sends any purchase Play still holds (a crash mid-buy). */
    fun start() {
        scope.launch {
            if (!connect()) return@launch
            loadOffers()
            reverifyHeldPurchases()
        }
    }

    /** Opens Google Play's purchase sheet for [offer]. Only a garage admin can buy. */
    fun buy(activity: Activity, offer: PlusOffer) {
        val garageId = membership.value.garageId
        if (garageId == null || !membership.value.isAdmin) {
            _status.value = BillingStatus.Failed("Only a shared garage's admin can start Plus.")
            return
        }
        _status.value = BillingStatus.Working
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(
                listOf(
                    BillingFlowParams.ProductDetailsParams.newBuilder()
                        .setProductDetails(offer.details)
                        .setOfferToken(offer.offerToken)
                        .build(),
                ),
            )
            .setObfuscatedAccountId(garageHash(garageId))
            .build()
        val result = client.launchBillingFlow(activity, params)
        if (result.responseCode != BillingClient.BillingResponseCode.OK) _status.value = BillingStatus.Failed(messageFor(result))
    }

    fun clearStatus() {
        _status.value = BillingStatus.Idle
    }

    private suspend fun connect(): Boolean = suspendCancellableCoroutine { cont ->
        if (client.isReady) {
            cont.resume(true)
            return@suspendCancellableCoroutine
        }
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (cont.isActive) cont.resume(result.responseCode == BillingClient.BillingResponseCode.OK)
            }

            override fun onBillingServiceDisconnected() {
                // enableAutoServiceReconnection reconnects on the next call.
            }
        })
    }

    private suspend fun loadOffers() {
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(
                listOf(
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(PRODUCT_ID)
                        .setProductType(BillingClient.ProductType.SUBS)
                        .build(),
                ),
            )
            .build()
        val details: List<ProductDetails> = suspendCancellableCoroutine { cont ->
            client.queryProductDetailsAsync(params) { result, found ->
                if (cont.isActive) {
                    cont.resume(if (result.responseCode == BillingClient.BillingResponseCode.OK) found.productDetailsList else emptyList())
                }
            }
        }
        _offers.value = details.flatMap { product ->
            // Play lists only offers this person is eligible for. Per base plan, show the trial
            // offer when there is one (first-time subscribers), else the plain base plan.
            product.subscriptionOfferDetails.orEmpty()
                .groupBy { it.basePlanId }
                .mapNotNull { (basePlanId, offers) ->
                    val trial = offers.firstOrNull { offer -> offer.pricingPhases.pricingPhaseList.any { it.priceAmountMicros == 0L } }
                    val chosen = trial ?: offers.firstOrNull { it.offerId == null } ?: offers.first()
                    val price = chosen.pricingPhases.pricingPhaseList.lastOrNull()?.formattedPrice ?: return@mapNotNull null
                    PlusOffer(basePlanId, price, freeTrial = trial != null, details = product, offerToken = chosen.offerToken)
                }
        }.sortedBy { if (it.basePlanId == "monthly") 0 else 1 }
    }

    private suspend fun reverifyHeldPurchases() {
        val purchases: List<Purchase> = suspendCancellableCoroutine { cont ->
            client.queryPurchasesAsync(
                QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build(),
            ) { result, list ->
                if (cont.isActive) cont.resume(if (result.responseCode == BillingClient.BillingResponseCode.OK) list else emptyList())
            }
        }
        // An acknowledged purchase is already known to the server (it acknowledges after verifying);
        // RTDN keeps it current. Only unacknowledged ones need sending again.
        purchases.filter { !it.isAcknowledged }.forEach { verify(it, quiet = true) }
    }

    private suspend fun verify(purchase: Purchase, quiet: Boolean = false) {
        if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED) {
            if (!quiet) _status.value = BillingStatus.Failed("Google Play is still processing the payment. Plus starts once it goes through.")
            return
        }
        val garageId = membership.value.garageId ?: return
        // The purchase belongs to the garage it was bought for, which may not be this phone's now.
        if (purchase.accountIdentifiers?.obfuscatedAccountId?.let { it != garageHash(garageId) } == true) return
        val outcome = runCatching { postVerify(garageId, purchase.purchaseToken) }
        _status.value = outcome.fold(
            onSuccess = { BillingStatus.Idle },
            onFailure = {
                Log.w(TAG, "verifyPurchase failed", it)
                if (quiet) BillingStatus.Idle else BillingStatus.Failed(it.message ?: "Couldn't confirm the purchase. Try again from Settings.")
            },
        )
    }

    private suspend fun postVerify(garageId: String, purchaseToken: String) = withContext(Dispatchers.IO) {
        val token = idToken() ?: error("Sign in to the shared garage again, then reopen Settings.")
        val body = buildJsonObject {
            put("garageId", garageId)
            put("purchaseToken", purchaseToken)
        }.toString().toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url(BuildConfig.PLUS_VERIFY_URL).post(body)
            .header("authorization", "Bearer $token").build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val message = runCatching {
                    json.parseToJsonElement(response.body.string()).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content
                }.getOrNull()
                error(message ?: "Couldn't confirm the purchase (${response.code}).")
            }
        }
    }

    private fun messageFor(result: BillingResult): String = when (result.responseCode) {
        BillingClient.BillingResponseCode.BILLING_UNAVAILABLE,
        BillingClient.BillingResponseCode.SERVICE_UNAVAILABLE,
        BillingClient.BillingResponseCode.SERVICE_DISCONNECTED -> "Google Play billing isn't available right now. Try again later."
        BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> "This Google account already has Plus. Manage it in Google Play."
        BillingClient.BillingResponseCode.ITEM_UNAVAILABLE -> "Plus isn't available in this Play Store yet."
        else -> "Google Play couldn't complete the purchase (${result.responseCode})."
    }

    companion object {
        private const val TAG = "BillingManager"
        const val PRODUCT_ID = "plus"
        const val MANAGE_URL = "https://play.google.com/store/account/subscriptions?sku=$PRODUCT_ID&package=com.garagelog.app"

        /** Must match functions/billing.js garageHash. */
        fun garageHash(garageId: String): String =
            MessageDigest.getInstance("SHA-256").digest("garage:$garageId".toByteArray())
                .joinToString("") { "%02x".format(it) }
    }
}
