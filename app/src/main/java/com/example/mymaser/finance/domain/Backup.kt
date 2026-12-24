package com.example.mymaser.finance.domain

/** A backup file can be tried against passwords without end, so a short one won't do. */
const val MIN_BACKUP_PASSWORD_LENGTH = 10

enum class PasswordProblem { TooShort, Different }

/** What's wrong with a new backup password, or null. It can't be recovered, so it's typed twice. */
fun checkBackupPassword(password: String, again: String): PasswordProblem? = when {
    password.length < MIN_BACKUP_PASSWORD_LENGTH -> PasswordProblem.TooShort
    password != again -> PasswordProblem.Different
    else -> null
}
