package com.mickstarify.zooforzotero.ZoteroAPI.Model

import com.google.gson.annotations.SerializedName

/**
 * Zotero's authorization to upload a file to its storage (web_api/v3/file_upload, asked
 * for with params=1): the S3 address, the form fields to post there with the file, and the
 * key to register the upload with.
 *
 * @param params every form field, in Zotero's order, posted as given: the policy they are
 *   signed with requires each one, and Zotero adds fields (x-amz-storage-class, 2026), so
 *   a fixed list of them fails with S3's 403 the day it does
 */
data class ZoteroUploadAuthorizationPojo(
    @SerializedName("url") val url: String,
    @SerializedName("params") val params: Map<String, String>,
    @SerializedName("uploadKey") val uploadKey: String
)
