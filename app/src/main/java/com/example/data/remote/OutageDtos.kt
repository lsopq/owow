package com.example.data.remote

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class HydraOptionsResponse(
    @Json(name = "hydra:member")
    val members: List<OptionMember> = emptyList(),
    @Json(name = "hydra:totalItems")
    val totalItems: Int = 0
)

@JsonClass(generateAdapter = true)
data class OptionMember(
    val id: Int = 0,
    @Json(name = "option_key")
    val optionKeySnake: String? = null,
    val optionKey: String? = null,
    val value: String? = null,
    val date: String? = null,
    val name: String? = null,
    val data: String? = null
)
