// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

import org.json.JSONArray
import org.json.JSONObject

fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }

fun JSONObject.str(key: String) = if (isNull(key)) "" else optString(key, "").trim()

fun cleanUrl(s: String) = s.replace("\\/", "/")
