package com.example.gateway.data.remote

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

interface AloGatewayApiService {

    // --- Internal Android Device Endpoints (/api/internal/communication/...) ---

    @POST("api/internal/communication/devices/enroll")
    suspend fun enrollDevice(
        @Header("X-Request-Id") requestId: String,
        @Body body: EnrollDeviceRequest
    ): Response<EnrollDeviceResponse>

    @POST("api/internal/communication/devices/heartbeat")
    suspend fun sendHeartbeat(
        @Header("Authorization") bearerToken: String,
        @Header("X-ALO-Device-Id") deviceId: String,
        @Header("X-ALO-Timestamp") timestamp: String,
        @Header("X-ALO-Signature") signature: String,
        @Header("X-Request-Id") requestId: String,
        @Body body: HeartbeatRequest
    ): Response<HeartbeatResponse>

    @POST("api/internal/communication/devices/token/rotate")
    suspend fun rotateDeviceToken(
        @Header("Authorization") bearerToken: String,
        @Header("X-ALO-Device-Id") deviceId: String,
        @Header("X-Request-Id") requestId: String,
        @Body body: RotateTokenRequest
    ): Response<RotateTokenResponse>

    @POST("api/internal/communication/devices/revoke")
    suspend fun revokeDevice(
        @Header("Authorization") bearerToken: String,
        @Header("X-ALO-Device-Id") deviceId: String,
        @Header("X-Request-Id") requestId: String,
        @Body body: RevokeDeviceRequest
    ): Response<ApiAckResponse>

    @GET("api/internal/communication/jobs/poll")
    suspend fun pollJobs(
        @Header("Authorization") bearerToken: String,
        @Header("X-ALO-Device-Id") deviceId: String,
        @Header("X-Request-Id") requestId: String,
        @Query("deviceId") deviceIdQuery: String,
        @Query("limit") limit: Int = 10
    ): Response<PollJobsResponse>

    @POST("api/internal/communication/jobs/{jobId}/status")
    suspend fun reportJobStatus(
        @Path("jobId") jobId: String,
        @Header("Authorization") bearerToken: String,
        @Header("X-ALO-Device-Id") deviceId: String,
        @Header("X-ALO-Timestamp") timestamp: String,
        @Header("X-ALO-Signature") signature: String,
        @Header("X-Request-Id") requestId: String,
        @Body body: ReportJobStatusRequest
    ): Response<ApiAckResponse>

    @POST("api/internal/communication/devices/inbound")
    suspend fun forwardInboundSms(
        @Header("Authorization") bearerToken: String,
        @Header("X-ALO-Device-Id") deviceId: String,
        @Header("X-Request-Id") requestId: String,
        @Body body: InboundSmsPayload
    ): Response<ApiAckResponse>

    // --- Public ALO Labs Communication Hub API v1 (/api/communication/v1/...) ---

    @GET("api/communication/v1/health")
    suspend fun checkPublicHealth(
        @Header("Authorization") bearerApiKey: String?,
        @Header("X-Request-Id") requestId: String
    ): Response<PublicHealthResponse>

    @GET("api/communication/v1/usage")
    suspend fun getPublicUsage(
        @Header("Authorization") bearerApiKey: String,
        @Header("X-Request-Id") requestId: String
    ): Response<UsageSummaryResponse>

    @POST("api/communication/v1/sms/send")
    suspend fun sendSmsViaPublicApi(
        @Header("Authorization") bearerApiKey: String,
        @Header("X-Request-Id") requestId: String,
        @Body body: SendSmsApiRequest
    ): Response<PublicApiResponse>

    @POST("api/communication/v1/email/send")
    suspend fun sendEmailViaPublicApi(
        @Header("Authorization") bearerApiKey: String,
        @Header("X-Request-Id") requestId: String,
        @Body body: SendEmailApiRequest
    ): Response<PublicApiResponse>

    @POST("api/communication/v1/otp/send")
    suspend fun sendOtpViaPublicApi(
        @Header("Authorization") bearerApiKey: String,
        @Header("X-Request-Id") requestId: String,
        @Body body: SendOtpApiRequest
    ): Response<PublicApiResponse>

    @POST("api/communication/v1/otp/verify")
    suspend fun verifyOtpViaPublicApi(
        @Header("Authorization") bearerApiKey: String,
        @Header("X-Request-Id") requestId: String,
        @Body body: VerifyOtpApiRequest
    ): Response<PublicApiResponse>
}
