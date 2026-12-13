package `in`.publicreport.app

internal data class TrackerText(
    val title: String,
    val lookup: String,
    val missing: String,
    val unavailable: String,
    val copy: String,
    val statuses: Map<String, String>,
)

internal fun trackerText(language: String): TrackerText {
    val words = when (language) {
        "te" -> listOf("ఫిర్యాదు స్థితి", "చూడండి", "ఫిర్యాదు దొరకలేదు", "మళ్లీ ప్రయత్నించండి", "ఐడీ కాపీ చేయండి", "సమర్పించబడింది", "పరిశీలనలో", "పని జరుగుతోంది", "పరిష్కరించబడింది")
        "hi" -> listOf("शिकायत की स्थिति", "देखें", "शिकायत नहीं मिली", "फिर कोशिश करें", "आईडी कॉपी करें", "जमा हुई", "समीक्षा में", "काम जारी है", "हल हो गई")
        "kn" -> listOf("ದೂರಿನ ಸ್ಥಿತಿ", "ನೋಡಿ", "ದೂರು ಸಿಗಲಿಲ್ಲ", "ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಿ", "ಐಡಿ ನಕಲಿಸಿ", "ಸಲ್ಲಿಸಲಾಗಿದೆ", "ಪರಿಶೀಲನೆಯಲ್ಲಿ", "ಕೆಲಸ ನಡೆಯುತ್ತಿದೆ", "ಪರಿಹರಿಸಲಾಗಿದೆ")
        "ta" -> listOf("புகாரின் நிலை", "பார்க்கவும்", "புகார் கிடைக்கவில்லை", "மீண்டும் முயலவும்", "ஐடியை நகலெடுக்கவும்", "சமர்ப்பிக்கப்பட்டது", "பரிசீலனையில்", "பணி நடக்கிறது", "தீர்க்கப்பட்டது")
        "mr" -> listOf("तक्रारीची स्थिती", "पहा", "तक्रार सापडली नाही", "पुन्हा प्रयत्न करा", "आयडी कॉपी करा", "सादर केली", "पुनरावलोकनात", "काम सुरू आहे", "निकाली निघाली")
        "bn" -> listOf("অভিযোগের অবস্থা", "দেখুন", "অভিযোগ পাওয়া যায়নি", "আবার চেষ্টা করুন", "আইডি কপি করুন", "জমা হয়েছে", "পর্যালোচনায়", "কাজ চলছে", "সমাধান হয়েছে")
        else -> listOf("Track report", "Check status", "Report not found", "Please try again", "Copy report ID", "Submitted", "Under review", "In progress", "Resolved")
    }
    val statuses = listOf("submitted", "under_review", "in_progress", "resolved").zip(words.drop(5)).toMap()
    return TrackerText(words[0], words[1], words[2], words[3], words[4], statuses)
}

internal fun greeting(language: String, hour: Int): String {
    val times = when (language) {
        "te" -> listOf("శుభోదయం", "శుభ మధ్యాహ్నం", "శుభ సాయంత్రం")
        "hi" -> listOf("सुप्रभात", "नमस्कार", "शुभ संध्या")
        "kn" -> listOf("ಶುಭೋದಯ", "ಶುಭ ಮಧ್ಯಾಹ್ನ", "ಶುಭ ಸಂಜೆ")
        "ta" -> listOf("காலை வணக்கம்", "மதிய வணக்கம்", "மாலை வணக்கம்")
        "mr" -> listOf("सुप्रभात", "शुभ दुपार", "शुभ संध्याकाळ")
        "bn" -> listOf("সুপ্রভাত", "শুভ অপরাহ্ণ", "শুভ সন্ধ্যা")
        else -> listOf("Good morning", "Good afternoon", "Good evening")
    }
    return times[when (hour) {
        in 4..11 -> 0
        in 12..16 -> 1
        else -> 2
    }]
}
