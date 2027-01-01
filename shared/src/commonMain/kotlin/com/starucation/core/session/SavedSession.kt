package com.starucation.core.session

import com.starucation.core.host.ApiHost
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.long
import com.starucation.core.json.obj
import com.starucation.core.json.parseObject
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import com.starucation.core.model.Me
import com.starucation.core.model.Role

// I8s1 (D-337): moved from androidApp's AppGraph.kt unchanged (there private), so the iOS session store (I8b1) reads
// the one saved shape both apps write.
/** A saved session as Android's AppGraph.saveSession wrote it, or null when it is not of that shape. */
fun parseSavedSession(text: String, host: ApiHost): SchoolSession? = try {
    val j = parseObject(text)
    val me = j.obj("me")
    Role.fromWire(me.str("role"))?.let { role ->
        SchoolSession(
            host = host,
            token = j.str("token"),
            expiresAtMillis = j.long("expiresAtMillis"),
            me = Me(
                me.str("id"), me.str("name"), role, me.str("schoolName"), me.strOrNull("expiresAt"),
                // A session saved before D-199, or from an answer without it, has none: the earlier keys stay.
                schoolId = me.strOrNull("schoolId")?.takeIf { it.isNotEmpty() },
            ),
        )
    }
} catch (ignored: JsonShapeException) { null }
