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
    @GET("users/{user}/items")
    fun getItems(
        @Header("If-Modified-Since-Version") ifModifiedSinceVersion: Int,
        @Path("user") user: String,
        @Query("start") index: Int,
        @Query("limit") limit: Int,
        @Query("itemType") itemType: String
    ): Observable<Response<ResponseBody>>

    /* Gets items since last update. */
    @GET("users/{user}/items")
    fun getItemsSince(
        @Header("If-Modified-Since-Version") ifModifiedSinceVersion: Int,
        @Path("user") user: String,
        @Query("since") modificationSinceVersion: Int,
        @Query("start") index: Int,
        @Query("limit") limit: Int,
        @Query("itemType") itemType: String
    ): Observable<Response<ResponseBody>>


    /* Top-level items only: no child attachments or notes (nor their annotations). */
    @GET("users/{user}/items/top")
    fun getTopItems(
        @Header("If-Modified-Since-Version") ifModifiedSinceVersion: Int,
        @Path("user") user: String,
        @Query("since") modificationSinceVersion: Int,
        @Query("start") index: Int,
        @Query("limit") limit: Int
    ): Observable<Response<ResponseBody>>

    @GET("groups/{groupID}/items/top")
    fun getTopItemsForGroup(
        @Header("If-Modified-Since-Version") ifModifiedSinceVersion: Int,
        @Path("groupID") groupID: Int,
        @Query("since") modificationSinceVersion: Int,
        @Query("start") index: Int,
        @Query("limit") limit: Int
    ): Observable<Response<ResponseBody>>

    /* An item's attachments and notes. */
    @GET("users/{user}/items/{itemKey}/children")
    fun getChildItems(
        @Path("user") user: String,
        @Path("itemKey") itemKey: String,
        @Query("limit") limit: Int
    ): Single<Response<ResponseBody>>

    /* An item's children of one type (an attachment's annotations), a page from [index]. */
    @GET("users/{user}/items/{itemKey}/children")
    fun getChildItemsOfType(
        @Path("user") user: String,
        @Path("itemKey") itemKey: String,
        @Query("itemType") itemType: String,
        @Query("start") index: Int,
        @Query("limit") limit: Int
    ): Single<Response<ResponseBody>>

    @GET("groups/{groupID}/items/{itemKey}/children")
    fun getChildItemsForGroup(
        @Path("groupID") groupID: Int,
        @Path("itemKey") itemKey: String,
        @Query("limit") limit: Int
    ): Single<Response<ResponseBody>>

    @GET("users/{user}/groups")
    fun getGroupInfo(
        @Path("user") userID: String,
        @Query("limit") limit: Int = GROUP_LIST_LIMIT
    ): Observable<List<GroupPojo>>

    // get items for the group ID
    @GET("groups/{groupID}/items")
    fun getItemsForGroup(
        @Header("If-Modified-Since-Version") ifModifiedSinceVersion: Int,
        @Path("groupID") groupID: Int,
        @Query("start") index: Int,
        @Query("limit") limit: Int,
        @Query("itemType") itemType: String
    ): Observable<Response<ResponseBody>>

    // get items for the group ID
    @GET("groups/{groupID}/items")
    fun getItemsForGroupSince(
        @Header("If-Modified-Since-Version") ifModifiedSinceVersion: Int,
        @Path("groupID") groupID: Int,
        @Query("since") modificationSinceVersion: Int,
        @Query("start") index: Int,
        @Query("limit") limit: Int,
        @Query("itemType") itemType: String
    ): Observable<Response<ResponseBody>>

    @GET("groups/{groupID}/collections")
    fun getCollectionsForGroup(
        @Header("If-Modified-Since-Version") ifModifiedSinceVersion: Int,
        @Path("groupID") groupID: Int,
        @Query("start") index: Int
    ): Observable<Response<List<CollectionPOJO>>>

    /**
     * A synced setting, as {"value": …, "version": N}; 404 when it isn't set. Always the
     * whole value: Zotero ignores If-Modified-Since-Version here (checked 2026-10-31), and
     * on /settings it compares the library's version, so every item edit sends them all.
     */
    @GET("users/{user}/settings/{setting}")
    fun getUserSetting(
        @Path("user") user: String,
        @Path("setting") setting: String,
    ): Call<JsonObject>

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

    @GET("groups/{groupID}/settings/{setting}")
    fun getGroupSetting(
        @Path("groupID") groupID: Int,
        @Path("setting") setting: String,
    ): Call<JsonObject>

    @GET("keys/{key}")
    fun getKeyInfo(
        @Path("key") key: String
    ): Call<KeyInfo>

    @GET("users/{user}/deleted")
    fun getDeletedEntriesSince(
        @Path("user") user: String,
        @Query("since") since: Int
    ): Observable<Response<DeletedEntriesPojo>>

    @GET("groups/{groupID}/deleted")
    fun getDeletedEntriesForGroupSince(
        @Path("groupID") user: Int,
        @Query("since") since: Int
    ): Observable<Response<DeletedEntriesPojo>>

    @GET("users/{user}/items/trash")
    fun getTrashedItemsForUser(
        @Header("If-Modified-Since-Version") ifModifiedSinceVersion: Int,
        @Path("user") user: String,
        @Query("since") since: Int,
        @Query("start") index: Int,
        @Query("itemType") itemType: String,
        @Query("limit") limit: Int
    ): Observable<Response<ResponseBody>>

    @GET("groups/{groupID}/items/trash")
    fun getTrashedItemsForGroup(
        @Header("If-Modified-Since-Version") ifModifiedSinceVersion: Int,
        @Path("groupID") groupID: Int,
        @Query("since") since: Int,
        @Query("start") index: Int,
        @Query("itemType") itemType: String,
        @Query("limit") limit: Int
    ): Observable<Response<ResponseBody>>

    @GET("users/{user}/collections")
    fun getCollections(
        @Header("If-Modified-Since-Version") ifModifiedSinceVersion: Int,
        @Path("user") user: String,
        @Query("start") index: Int
    ): Observable<Response<List<CollectionPOJO>>>

    @Streaming
    @GET("users/{user}/items/{itemKey}/file")
    fun getFileForUser(
        @Path("user") user: String,
        @Path("itemKey") itemKey: String
    ): Observable<Response<ResponseBody>>

    @Streaming
    @GET("groups/{group}/items/{itemKey}/file")
    fun getFileForGroup(
        @Path("group") group: Int,
        @Path("itemKey") itemKey: String
    ): Observable<Response<ResponseBody>>

    @POST("users/{user}/items")
    fun writeItem(
        @Path("user") user: String,
        @Body json: JsonArray
    ): Call<ResponseBody>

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