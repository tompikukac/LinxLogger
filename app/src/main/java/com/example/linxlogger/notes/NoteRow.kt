package com.example.linxlogger.notes

import com.example.linxlogger.data.NoteEntity

/** A note as the screens show it: the glucose value at its time (null = no reading then) and its upload state. */
data class NoteRow(val note: NoteEntity, val mmol: Double?, val waitingForUpload: Boolean)
