package com.ai.playtv.model.network.service.artwork

import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Streaming
import retrofit2.http.Url

/** Bounded reads of a video or playlist for cover frames; the repository closes every body. */
interface MediaSampleService {
    @Streaming @GET
    suspend fun get(@Url url: String, @Header("Range") range: String? = null): Response<ResponseBody>
}
