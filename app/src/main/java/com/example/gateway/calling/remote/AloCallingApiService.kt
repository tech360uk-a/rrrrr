package com.example.gateway.calling.remote

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

interface AloCallingApiService {

    @GET("api/calls/counselors/availability")
    suspend fun getAvailableCounselors(
        @Header("Authorization") bearerToken: String,
        @Header("X-ALO-Role") actorRole: String,
        @Header("X-ALO-Branch-Id") branchId: String,
        @Header("X-Request-Id") requestId: String
    ): Response<AvailableCounselorsResponse>

    @POST("api/calls/counselors/availability")
    suspend fun updateCounselorPresence(
        @Header("Authorization") bearerToken: String,
        @Header("X-Request-Id") requestId: String,
        @Body body: PresenceUpdateRequest
    ): Response<CallActionResponse>

    @POST("api/calls")
    suspend fun initiateCall(
        @Header("Authorization") bearerToken: String,
        @Header("X-Request-Id") requestId: String,
        @Body body: InitiateCallRequest
    ): Response<InitiateCallResponse>

    @POST("api/calls/{id}/accept")
    suspend fun acceptCall(
        @Path("id") callId: String,
        @Header("Authorization") bearerToken: String,
        @Header("X-Request-Id") requestId: String,
        @Body body: CallActionRequest
    ): Response<CallActionResponse>

    @POST("api/calls/{id}/reject")
    suspend fun rejectCall(
        @Path("id") callId: String,
        @Header("Authorization") bearerToken: String,
        @Header("X-Request-Id") requestId: String,
        @Body body: CallActionRequest
    ): Response<CallActionResponse>

    @POST("api/calls/{id}/end")
    suspend fun endCall(
        @Path("id") callId: String,
        @Header("Authorization") bearerToken: String,
        @Header("X-Request-Id") requestId: String,
        @Body body: CallActionRequest
    ): Response<CallActionResponse>

    @POST("api/calls/{id}/transfer")
    suspend fun transferCall(
        @Path("id") callId: String,
        @Header("Authorization") bearerToken: String,
        @Header("X-Request-Id") requestId: String,
        @Body body: CallActionRequest
    ): Response<CallActionResponse>

    @POST("api/calls/{id}/feedback")
    suspend fun submitFeedback(
        @Path("id") callId: String,
        @Header("Authorization") bearerToken: String,
        @Header("X-Request-Id") requestId: String,
        @Body body: CallFeedbackRequest
    ): Response<CallActionResponse>

    @GET("api/calls")
    suspend fun getCallHistory(
        @Header("Authorization") bearerToken: String,
        @Header("X-ALO-Branch-Id") branchId: String,
        @Header("X-Request-Id") requestId: String,
        @Query("studentId") studentId: String? = null
    ): Response<CallActionResponse>
}
