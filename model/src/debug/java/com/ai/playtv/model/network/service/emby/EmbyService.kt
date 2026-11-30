package com.ai.playtv.model.network.service.emby

import com.ai.playtv.model.bean.net.emby.EmbyAuthResultDto
import com.ai.playtv.model.bean.net.emby.EmbyItemsDto
import com.ai.playtv.model.bean.net.emby.EmbyLoginDto
import com.ai.playtv.model.bean.net.emby.EmbyPlaybackInfoDto
import com.ai.playtv.model.bean.net.emby.EmbyPlaybackInfoRequestDto
import com.ai.playtv.model.bean.net.emby.EmbyPublicInfoDto
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.QueryMap
import retrofit2.http.Streaming
import retrofit2.http.Url

/**
 * Emby endpoints addressed by absolute URL: each user server has its own base address. Signed-in
 * calls send the access token in `X-Emby-Token`; the token never goes into these request URLs.
 */
interface EmbyService {
    @GET suspend fun publicInfo(@Url url: String): EmbyPublicInfoDto
    @POST suspend fun authenticate(@Url url: String, @Header("X-Emby-Authorization") authorization: String,
        @Body login: EmbyLoginDto): EmbyAuthResultDto

    /** `/Users/{userId}/Views` and `/Users/{userId}/Items`. */
    @GET suspend fun items(@Url url: String, @Header("X-Emby-Token") token: String,
        @QueryMap query: Map<String, String> = emptyMap()): EmbyItemsDto

    /** `/Items/{id}/PlaybackInfo`; the server answers with stream choices for the device profile. */
    @POST suspend fun playbackInfo(@Url url: String, @Header("X-Emby-Token") token: String,
        @Header("X-Emby-Authorization") authorization: String, @QueryMap query: Map<String, String>,
        @Body body: EmbyPlaybackInfoRequestDto): EmbyPlaybackInfoDto

    /** Poster bytes; the repository closes the body and enforces a size limit. */
    @Streaming @GET suspend fun image(@Url url: String, @Header("X-Emby-Token") token: String): Response<ResponseBody>
}
