package com.omahelfer.app.scans

enum class ScanMode(
    val id: String,
    val badgeLabel: String,
    val cameraLabel: String,
    val emailSubjectPrefix: String,
    val telegramPrefix: String,
    val filePrefix: String,
    val omaGenericError: String
) {
    RECIPE(
        id = "recipe",
        badgeLabel = "REZEPT",
        cameraLabel = "Rezept",
        emailSubjectPrefix = "Neues Rezept von Oma",
        telegramPrefix = "Rezept von Oma",
        filePrefix = "Rezept",
        omaGenericError = "Das letzte Rezept konnte nicht gespeichert werden. Bitte nochmal versuchen."
    ),
    HANDWRITING(
        id = "handwriting",
        badgeLabel = "HANDSCHRIFT",
        cameraLabel = "Handschrift",
        emailSubjectPrefix = "Neue Handschrift von Oma",
        telegramPrefix = "Handschrift von Oma",
        filePrefix = "Handschrift",
        omaGenericError = "Der letzte Text konnte nicht gespeichert werden. Bitte nochmal versuchen."
    );

    companion object {
        fun fromId(id: String?): ScanMode =
            entries.firstOrNull { it.id == id } ?: RECIPE
    }
}

data class IngredientGroup(
    val groupTitle: String,
    val items: List<String>
)

data class TextSection(
    val heading: String,
    val paragraphs: List<String>,
    val bullets: List<String>
)

sealed class ParsedScanDocument {
    abstract val mode: ScanMode
    abstract val title: String
    abstract val rawJson: String

    data class Recipe(
        val isRecipe: Boolean,
        override val title: String,
        val subtitle: String,
        val servings: String,
        val duration: String,
        val ingredientGroups: List<IngredientGroup>,
        val steps: List<String>,
        val tips: List<String>,
        override val rawJson: String
    ) : ParsedScanDocument() {
        override val mode: ScanMode = ScanMode.RECIPE
    }

    data class Handwriting(
        val isReadableText: Boolean,
        override val title: String,
        val dateOrContext: String,
        val sections: List<TextSection>,
        val notes: List<String>,
        override val rawJson: String
    ) : ParsedScanDocument() {
        override val mode: ScanMode = ScanMode.HANDWRITING
    }
}

enum class ScanJobStatus {
    PENDING,
    PROCESSING,
    DONE,
    FAILED
}

data class ScanRecord(
    val id: String,
    val mode: ScanMode,
    val createdAtMillis: Long,
    val title: String,
    val status: ScanJobStatus,
    val pdfPath: String,
    val photoPath: String,
    val deliveryInfo: String,
    val errorDetails: String
)
