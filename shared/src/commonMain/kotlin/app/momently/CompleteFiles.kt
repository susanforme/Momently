package app.momently

import app.momently.data.ArchiveInput
import app.momently.data.ArchiveReport

interface CompleteFiles {
    suspend fun saveArchive(write: suspend ((ByteArray) -> Unit) -> ArchiveReport): ArchiveReport?
    suspend fun openArchive(): (() -> ArchiveInput)?
}

interface LocalBackupFiles {
    suspend fun saveLocal(
        backup: app.momently.media.LibraryBackup,
        write: suspend ((ByteArray) -> Unit) -> ArchiveReport,
    ): ArchiveReport
}
