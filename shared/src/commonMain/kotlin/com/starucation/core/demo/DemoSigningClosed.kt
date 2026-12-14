package com.starucation.core.demo

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.SignValue
import com.starucation.core.data.SigningData
import com.starucation.core.data.SigningList
import com.starucation.core.data.SigningSession

/**
 * The demo keeps its own documents to sign (journey 14.1, [com.starucation.core.data.SignaturesData]), so the real
 * signing area (wiring step 8c, D-097) answers "not open to the app" in the demo: nothing is read or sent anywhere.
 */
object DemoSigningClosed : SigningData {
    private val closed = ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun signingList(): ApiResult<SigningList> = closed
    override suspend fun signingSession(id: String): ApiResult<SigningSession> = closed
    override suspend fun signingDocument(id: String): ApiResult<ByteArray> = closed
    override suspend fun sign(id: String, session: SigningSession, values: Map<String, SignValue>): ApiResult<SigningSession> = closed
}
