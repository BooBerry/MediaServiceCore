package com.liskovsoft.googleapi.drive3.data

/**
 * The signed-in user of a Drive sign-in: https://developers.google.com/drive/api/reference/rest/v3/about
 */
internal data class About(
    val user: User?
) {
    internal data class User(
        val emailAddress: String?
    )
}
