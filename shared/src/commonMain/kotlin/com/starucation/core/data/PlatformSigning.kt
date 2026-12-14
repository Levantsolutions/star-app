package com.starucation.core.data

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.SigningApi
import com.starucation.core.capability.PlatformFeatures

/**
 * Signing in real mode (contract step 1.3 part 2b, feature `signing`, wiring step 8c). Reading the list, a session and
 * its document needs the answer to list `signing`; a signature needs it for writing. Without it nothing is sent. The
 * platform lists `signing` for every role but pupil.
 */
class PlatformSigning(
    private val api: SigningApi,
    private val token: () -> String,
    private val answers: CapabilityHolder,
) : SigningData {
    private val reads get() = answers.value.has(PlatformFeatures.SIGNING)
    private val writes get() = answers.value.canWrite(PlatformFeatures.SIGNING)
    private val closed = ApiResult.Failed(ApiError.NotOpenToApp)

    override suspend fun signingList(): ApiResult<SigningList> = if (reads) api.list(token()) else closed

    override suspend fun signingSession(id: String): ApiResult<SigningSession> = if (reads) api.session(token(), id) else closed

    override suspend fun signingDocument(id: String): ApiResult<ByteArray> = if (reads) api.document(token(), id) else closed

    override suspend fun sign(id: String, session: SigningSession, values: Map<String, SignValue>): ApiResult<SigningSession> =
        if (writes) api.sign(token(), id, session, values) else closed
}
