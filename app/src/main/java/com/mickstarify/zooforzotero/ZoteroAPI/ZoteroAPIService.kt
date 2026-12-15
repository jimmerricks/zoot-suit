package com.mickstarify.zooforzotero.ZoteroAPI

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.mickstarify.zooforzotero.ZoteroAPI.Model.CollectionPOJO
import com.mickstarify.zooforzotero.ZoteroAPI.Model.DeletedEntriesPojo
import com.mickstarify.zooforzotero.ZoteroAPI.Model.GroupPojo
import com.mickstarify.zooforzotero.ZoteroAPI.Model.KeyInfo
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Single
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Call
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.Field
import retrofit2.http.FormUrlEncoded
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Multipart
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming
import retrofit2.http.Url


/** Most groups asked for at once; Zotero's default page is 25. */
const val GROUP_LIST_LIMIT = 100

interface ZoteroAPIService {
    /*
     * Reads that work the same on My Library and on a group take [library]: "users/<userID>"
     * or "groups/<groupID>" (ZoteroAPI.library), put into the path as it is.
     */

    /** A page of items; [since] (a library version) leaves out those not changed after it. */
    @GET("{library}/items")
    fun getItems(
        @Header("If-Modified-Since-Version") ifModifiedSinceVersion: Int,
        @Path("library", encoded = true) library: String,
        @Query("since") since: Int?,
        @Query("start") index: Int,
        @Query("limit") limit: Int,
        @Query("itemType") itemType: String
    ): Observable<Response<ResponseBody>>

    /* Top-level items only: no child attachments or notes (nor their annotations). */
    @GET("{library}/items/top")
    fun getTopItems(
        @Header("If-Modified-Since-Version") ifModifiedSinceVersion: Int,
        @Path("library", encoded = true) library: String,
        @Query("since") since: Int,
        @Query("start") index: Int,
        @Query("limit") limit: Int
    ): Observable<Response<ResponseBody>>

    /* An item's children: its attachments and notes, or those of [itemType] (an attachment's annotations). */
    @GET("{library}/items/{itemKey}/children")
    fun getChildItems(
        @Path("library", encoded = true) library: String,
        @Path("itemKey") itemKey: String,
        @Query("limit") limit: Int,
        @Query("itemType") itemType: String? = null,
        @Query("start") index: Int? = null,
    ): Single<Response<ResponseBody>>

    @GET("{library}/items/trash")
    fun getTrashedItems(
        @Header("If-Modified-Since-Version") ifModifiedSinceVersion: Int,
        @Path("library", encoded = true) library: String,
        @Query("since") since: Int,
        @Query("start") index: Int,
        @Query("itemType") itemType: String,
        @Query("limit") limit: Int
    ): Observable<Response<ResponseBody>>

    @GET("{library}/collections")
    fun getCollections(
        @Header("If-Modified-Since-Version") ifModifiedSinceVersion: Int,
        @Path("library", encoded = true) library: String,
        @Query("start") index: Int
    ): Observable<Response<List<CollectionPOJO>>>

    @GET("{library}/deleted")
    fun getDeletedEntriesSince(
        @Path("library", encoded = true) library: String,
        @Query("since") since: Int
    ): Observable<Response<DeletedEntriesPojo>>

    /**
     * A synced setting, as {"value": …, "version": N}; 404 when it isn't set. Always the
     * whole value: Zotero ignores If-Modified-Since-Version here (checked 2026-10-31), and
     * on /settings it compares the library's version, so every item edit sends them all.
     */
    @GET("{library}/settings/{setting}")
    fun getSetting(
        @Path("library", encoded = true) library: String,
        @Path("setting") setting: String,
    ): Call<JsonObject>

    @Streaming
    @GET("{library}/items/{itemKey}/file")
    fun getFile(
        @Path("library", encoded = true) library: String,
        @Path("itemKey") itemKey: String
    ): Observable<Response<ResponseBody>>

    @GET("users/{user}/groups")
    fun getGroupInfo(
        @Path("user") userID: String,
        @Query("limit") limit: Int = GROUP_LIST_LIMIT
    ): Observable<List<GroupPojo>>

    /**
     * The user's settings changed since settings version [since] (0: all), as {name:
     * {"value": …, "version": N}}; Last-Modified-Version is the version they are as of.
     * Reading positions are among them, for group items too (lastPageIndex_g…).
     */
    @GET("users/{user}/settings")
    fun getUserSettingsSince(
        @Path("user") user: String,
        @Query("since") since: Int,
    ): Call<JsonObject>

    /**
     * Sets one of the user's settings to {"value": …}. [version] is the setting's own (0:
     * create): 412 if it changed in Zotero since, 204 with the new Last-Modified-Version.
     */
    @PUT("users/{user}/settings/{setting}")
    fun putUserSetting(
        @Path("user") user: String,
        @Path("setting") setting: String,
        @Header("If-Unmodified-Since-Version") version: Int,
        @Body body: JsonObject,
    ): Call<Void>

    @GET("keys/{key}")
    fun getKeyInfo(
        @Path("key") key: String
    ): Call<KeyInfo>

    @POST("users/{user}/items")
    fun createItems(
        @Path("user") user: String,
        @Body json: JsonArray
    ): Observable<Response<ResponseBody>>

    /** Up to 50 items by key ([itemKeys] comma-separated), trashed ones too. */
    @GET("users/{user}/items")
    fun getItemsByKey(
        @Path("user") user: String,
        @Query("itemKey") itemKeys: String,
        @Query("includeTrashed") includeTrashed: Int = 1,
        @Query("limit") limit: Int = 50,
    ): Observable<Response<ResponseBody>>

    @GET("users/{user}/items/{itemKey}")
    fun getItem(
        @Path("user") user: String,
        @Path("itemKey") itemKey: String
    ): Observable<Response<ResponseBody>>

    @PATCH("users/{user}/items/{itemKey}")
    fun patchItem(
        @Path("user") user: String,
        @Path("itemKey") itemKey: String,
        @Body json: JsonObject,
        @Header("If-Unmodified-Since-Version") ifUnmodifiedSinceVersion: Int
    ): Observable<Response<ResponseBody>>

    @DELETE("users/{user}/items/{itemKey}")
    fun deleteItem(
        @Path("user") user: String,
        @Path("itemKey") itemKey: String,
        @Header("If-Unmodified-Since-Version") ifUnmodifiedSinceVersion: Int
    ): Call<ResponseBody>

    // Zotero wants these as a form-encoded body (web_api/v3/file_upload); they were
    // sent as query parameters with a JSON string "Content-Type: …" as the body
    @FormUrlEncoded
    @POST("users/{user}/items/{itemKey}/file")
    fun uploadAttachmentAuthorization(
        @Path("user") user: String,
        @Path("itemKey") itemKey: String,
        @Field("md5") md5: String,
        @Field("filename") filename: String,
        @Field("filesize") filesize: Long,
        @Field("mtime") mtime: Long,
        @Query("params") params: Int = 1,
        // exactly one of the two: If-Match with the server's md5 to replace a file,
        // If-None-Match: * for an attachment without one (null headers aren't sent)
        @Header("If-Match") ifMatch: String?,
        @Header("If-None-Match") ifNoneMatch: String?
    ): Observable<Response<ResponseBody>>

    @FormUrlEncoded
    @POST("users/{user}/items/{itemKey}/file")
    fun registerUpload(
        @Path("user") user: String,
        @Path("itemKey") itemKey: String,
        @Field("upload") uploadKey: String,
        @Header("If-Match") ifMatch: String?,
        @Header("If-None-Match") ifNoneMatch: String?
    ): Observable<Response<ResponseBody>>

    @Multipart
    @POST
    fun uploadAttachmentToAmazonMulti(
        @Url url: String,
        @Part("key") key: RequestBody,
        @Part("acl") acl: RequestBody,
        @Part("Content-MD5") content_MD5: RequestBody,
        @Part("success_action_status") success_action_status: RequestBody,
        @Part("policy") policy: RequestBody,
        @Part("x-amz-algorithm") x_amz_algorithm: RequestBody,
        @Part("x-amz-credential") x_amz_credential: RequestBody,
        @Part("x-amz-date") x_amz_date: RequestBody,
        @Part("x-amz-signature") x_amz_signature: RequestBody,
        @Part("x-amz-security-token") x_amz_security_token: RequestBody?, // null: part left out
        @Part("file") attachmentData: RequestBody
    ): Observable<Response<ResponseBody>>
}