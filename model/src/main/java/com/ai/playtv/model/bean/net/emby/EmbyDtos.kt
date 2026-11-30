package com.ai.playtv.model.bean.net.emby

import com.ai.playtv.support.network.json.JsonModel
import com.google.gson.annotations.SerializedName

/** `GET /System/Info/Public`: readable without signing in. */
@JsonModel data class EmbyPublicInfoDto(
    @SerializedName("ServerName") val serverName: String?,
    @SerializedName("Id") val id: String?,
)

/** `POST /Users/AuthenticateByName` request body; the password is sent once and never stored. */
@JsonModel data class EmbyLoginDto(@SerializedName("Username") val username: String, @SerializedName("Pw") val password: String)

@JsonModel data class EmbyAuthResultDto(
    @SerializedName("AccessToken") val accessToken: String?,
    @SerializedName("ServerId") val serverId: String?,
    @SerializedName("User") val user: EmbyUserDto?,
)

@JsonModel data class EmbyUserDto(@SerializedName("Id") val id: String?, @SerializedName("Name") val name: String?)

/** `GET /Users/{userId}/Views` and `GET /Users/{userId}/Items`. */
@JsonModel data class EmbyItemsDto(
    @SerializedName("Items") val items: List<EmbyItemDto>?,
    @SerializedName("TotalRecordCount") val totalRecordCount: Int?,
)

@JsonModel data class EmbyItemDto(
    @SerializedName("Id") val id: String?,
    @SerializedName("Name") val name: String?,
    @SerializedName("Type") val type: String?,
    @SerializedName("CollectionType") val collectionType: String?,
    @SerializedName("IsFolder") val isFolder: Boolean?,
    @SerializedName("ProductionYear") val productionYear: Int?,
    @SerializedName("IndexNumber") val indexNumber: Int?,
    @SerializedName("ParentIndexNumber") val parentIndexNumber: Int?,
    @SerializedName("RunTimeTicks") val runTimeTicks: Long?,
    @SerializedName("ImageTags") val imageTags: Map<String, String>?,
)

/** `POST /Items/{id}/PlaybackInfo` body; reports what the TV can play so the server picks a stream. */
@JsonModel data class EmbyPlaybackInfoRequestDto(
    @SerializedName("UserId") val userId: String,
    @SerializedName("MaxStreamingBitrate") val maxStreamingBitrate: Long,
    @SerializedName("StartTimeTicks") val startTimeTicks: Long,
    @SerializedName("MaxAudioChannels") val maxAudioChannels: Int,
    @SerializedName("EnableDirectPlay") val enableDirectPlay: Boolean,
    @SerializedName("EnableDirectStream") val enableDirectStream: Boolean,
    @SerializedName("EnableTranscoding") val enableTranscoding: Boolean,
    @SerializedName("DeviceProfile") val deviceProfile: EmbyDeviceProfileDto,
)

@JsonModel data class EmbyDeviceProfileDto(
    @SerializedName("Name") val name: String,
    @SerializedName("MaxStreamingBitrate") val maxStreamingBitrate: Long,
    @SerializedName("DirectPlayProfiles") val directPlayProfiles: List<EmbyDirectPlayProfileDto>,
    @SerializedName("TranscodingProfiles") val transcodingProfiles: List<EmbyTranscodingProfileDto>,
    @SerializedName("SubtitleProfiles") val subtitleProfiles: List<EmbySubtitleProfileDto>,
)

@JsonModel data class EmbyDirectPlayProfileDto(
    @SerializedName("Container") val container: String,
    @SerializedName("VideoCodec") val videoCodec: String,
    @SerializedName("AudioCodec") val audioCodec: String,
    @SerializedName("Type") val type: String,
)

@JsonModel data class EmbyTranscodingProfileDto(
    @SerializedName("Container") val container: String,
    @SerializedName("Type") val type: String,
    @SerializedName("VideoCodec") val videoCodec: String,
    @SerializedName("AudioCodec") val audioCodec: String,
    @SerializedName("Protocol") val protocol: String,
    @SerializedName("Context") val context: String,
    @SerializedName("MaxAudioChannels") val maxAudioChannels: String,
    @SerializedName("MinSegments") val minSegments: Int,
    @SerializedName("BreakOnNonKeyFrames") val breakOnNonKeyFrames: Boolean,
)

@JsonModel data class EmbySubtitleProfileDto(@SerializedName("Format") val format: String, @SerializedName("Method") val method: String)

@JsonModel data class EmbyPlaybackInfoDto(
    @SerializedName("MediaSources") val mediaSources: List<EmbyMediaSourceDto>?,
    @SerializedName("PlaySessionId") val playSessionId: String?,
    @SerializedName("ErrorCode") val errorCode: String?,
)

@JsonModel data class EmbyMediaSourceDto(
    @SerializedName("Id") val id: String?,
    @SerializedName("Container") val container: String?,
    @SerializedName("SupportsDirectPlay") val supportsDirectPlay: Boolean?,
    @SerializedName("SupportsDirectStream") val supportsDirectStream: Boolean?,
    @SerializedName("SupportsTranscoding") val supportsTranscoding: Boolean?,
    @SerializedName("DirectStreamUrl") val directStreamUrl: String?,
    @SerializedName("TranscodingUrl") val transcodingUrl: String?,
    @SerializedName("TranscodingSubProtocol") val transcodingSubProtocol: String?,
)
