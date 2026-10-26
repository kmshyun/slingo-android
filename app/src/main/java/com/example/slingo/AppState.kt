package com.example.slingo

import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import java.util.Calendar
import kotlin.math.roundToInt
import kotlin.reflect.KProperty

// ==========================================================================
// 앱 전역 영속 상태(SharedPreferences 기반).
// 홈/프로필/설정의 모든 값이 이 클래스를 통해 실제로 저장·갱신되며,
// 학습·게임 진행이 XP/연속학습/정확도/오답노트 등에 실시간 반영된다.
// ==========================================================================

private const val XP_PER_TIER = 800          // 티어 한 단계당 필요 XP
private const val DAY_MS = 86_400_000L        // 하루(ms)

// 최근 이용 항목(제목 + 시각). 상대 시간과 색상은 파생 계산.
data class RecentEntry(val title: String, val timeMillis: Long)

// 최근 항목 카드의 박스 색을 제목으로 매핑.
fun recentBoxColor(title: String): Color = when {
    title.contains("낚시") -> Color(0xFFE3E0FF)
    title.contains("오답") -> Color(0xFFE0F2E9)
    title.contains("시뮬") || title.contains("롤플") -> Color(0xFFF5EAD6)
    title.contains("문장") -> Color(0xFFE0F2E9)
    title.contains("난이도") || title.contains("Class") -> Color(0xFFF5EAD6)
    else -> Color(0xFFE3E0FF)
}

// 상대 시간 문자열("방금", "N분 전", "어제" 등).
fun relativeTime(fromMillis: Long, now: Long): String {
    val diff = (now - fromMillis).coerceAtLeast(0)
    val min = diff / 60_000
    return when {
        diff < 60_000 -> "방금"
        min < 60 -> "${min}분 전"
        min < 1440 -> "${min / 60}시간 전"
        min < 2880 -> "어제"
        else -> "${min / 1440}일 전"
    }
}

// ===== 라이트/다크 팔레트 =====
data class AppPalette(
    val screen: Color,       // 화면 배경
    val card: Color,         // 카드/서피스
    val textPrimary: Color,  // 주요 텍스트
    val textSecondary: Color,// 보조 텍스트
    val chip: Color,         // 옅은 칩/입력 배경
    val isDark: Boolean,
)

val LightPalette = AppPalette(
    screen = Color(0xFFF5F2EB),
    card = Color.White,
    textPrimary = Color(0xFF1A1A1A),
    textSecondary = Color(0xFF8A8A8A),
    chip = Color(0xFFF0EEE8),
    isDark = false,
)

val DarkPalette = AppPalette(
    screen = Color(0xFF121218),
    card = Color(0xFF1E1E28),
    textPrimary = Color(0xFFF2F2F5),
    textSecondary = Color(0xFF9A9AA5),
    chip = Color(0xFF2A2A36),
    isDark = true,
)

val LocalAppState = staticCompositionLocalOf<ProfileData> { error("AppState not provided") }
val LocalAppPalette = staticCompositionLocalOf { LightPalette }

class ProfileData(private val prefs: SharedPreferences) {

    // ---- 영속 위임자들 ----
    private inner class PrefString(val key: String, def: String) {
        private val st = mutableStateOf(prefs.getString(key, def) ?: def)
        operator fun getValue(t: Any?, p: KProperty<*>) = st.value
        operator fun setValue(t: Any?, p: KProperty<*>, v: String) {
            st.value = v; prefs.edit().putString(key, v).apply()
        }
    }
    private inner class PrefBool(val key: String, def: Boolean) {
        private val st = mutableStateOf(prefs.getBoolean(key, def))
        operator fun getValue(t: Any?, p: KProperty<*>) = st.value
        operator fun setValue(t: Any?, p: KProperty<*>, v: Boolean) {
            st.value = v; prefs.edit().putBoolean(key, v).apply()
        }
    }
    private inner class PrefInt(val key: String, def: Int) {
        private val st = mutableStateOf(prefs.getInt(key, def))
        operator fun getValue(t: Any?, p: KProperty<*>) = st.value
        operator fun setValue(t: Any?, p: KProperty<*>, v: Int) {
            st.value = v; prefs.edit().putInt(key, v).apply()
        }
    }
    private inner class PrefFloat(val key: String, def: Float) {
        private val st = mutableStateOf(prefs.getFloat(key, def))
        operator fun getValue(t: Any?, p: KProperty<*>) = st.value
        operator fun setValue(t: Any?, p: KProperty<*>, v: Float) {
            st.value = v; prefs.edit().putFloat(key, v).apply()
        }
    }

    // ---- 편집 가능한 프로필 정보 ----
    var name by PrefString("name", "김수어")
    var userId by PrefString("userId", "@sn_kim")
    var website by PrefString("website", "")
    var todayQuote by PrefString("todayQuote", "오늘도 한 단어씩")
    var accountPrivate by PrefBool("accountPrivate", true)
    var notifications by PrefBool("notifications", false)
    var accessibility by PrefBool("accessibility", false) // 손쉬운 사용(큰 글씨)
    var darkMode by PrefBool("darkMode", false)
    var useEmblem by PrefBool("useEmblem", true)

    private var photoUriStr by PrefString("photoUri", "")
    var photoUri: Uri?
        get() = photoUriStr.takeIf { it.isNotEmpty() }?.let { Uri.parse(it) }
        set(v) { photoUriStr = v?.toString() ?: "" }

    // ---- 실제 통계(원천 값) ----
    private var xp by PrefInt("xp", 0)
    private var learnedWordsCount by PrefInt("learnedWords", 0)
    private var completedLessonsCount by PrefInt("completedLessons", 0)
    private var bestScoreValue by PrefInt("bestScore", 0)
    private var accSum by PrefFloat("accSum", 0f)  // 정확도(%) 누적 합
    private var accCount by PrefInt("accCount", 0)

    // ---- 파생 통계(화면 표시용 문자열, 기존 호출부 호환) ----
    private val tierIndex: Int get() = (xp / XP_PER_TIER).coerceIn(0, TIER_EMBLEMS.size - 1)
    val tier: String get() = TIER_EMBLEMS[tierIndex].label
    // 티어 해금 판정용 공개 접근자(0=Beg … 5=Master).
    val tierLevel: Int get() = tierIndex

    // XP

    val currentXP: String get() = xp.toString()
    val currentXp: String get() = xp.toString()
    val targetXp: String get() = ((tierIndex + 1) * XP_PER_TIER).toString()
    val totalXp: Int get() = xp
    val streakDays: String get() = streakCount.toString()
    val learnedWords: String get() = learnedWordsCount.toString()
    val accuracy: String get() = (if (accCount > 0) (accSum / accCount).roundToInt() else 0).toString()
    val bestScore: String get() = bestScoreValue.toString()
    val completedLessons: String get() = completedLessonsCount.toString()

    val avatarInitial: String get() = name.trim().firstOrNull()?.uppercase() ?: "?"

    val xpProgress: Float
        get() = ((xp - tierIndex * XP_PER_TIER).toFloat() / XP_PER_TIER).coerceIn(0f, 1f)

    // ---- 학습한 날짜 집합(연속학습/주간 스트릭의 원천) ----
    private val studyDays = mutableStateListOf<Long>().also { list ->
        prefs.getString("studyDays", "")?.split(",")
            ?.mapNotNull { it.trim().toLongOrNull() }
            ?.let { list.addAll(it) }
    }
    private fun persistStudyDays() {
        prefs.edit().putString("studyDays", studyDays.joinToString(",")).apply()
    }

    // 오늘의 로컬 날짜 인덱스(자정 기준).
    private fun todayIndex(): Long {
        val now = System.currentTimeMillis()
        val tz = java.util.TimeZone.getDefault()
        return (now + tz.getOffset(now)) / DAY_MS
    }

    // 오늘 학습한 것으로 표시(중복 없이 추가).
    fun markStudiedToday() {
        val today = todayIndex()
        if (!studyDays.contains(today)) {
            studyDays.add(today)
            persistStudyDays()
        }
    }

    // 오늘(또는 어제)부터 거슬러 올라간 연속 학습 일수.
    val streakCount: Int
        get() {
            val today = todayIndex()
            var d = if (studyDays.contains(today)) today else today - 1
            var s = 0
            while (studyDays.contains(d)) { s++; d-- }
            return s
        }

    // 이번 주 월~일(i=0 월 … 6 일)의 학습 여부.
    private fun mondayIndex(): Long {
        val today = todayIndex()
        val cal = Calendar.getInstance()
        val dow = cal.get(Calendar.DAY_OF_WEEK) // 1=일 … 7=토
        val offsetFromMonday = ((dow + 5) % 7)  // 월=0 … 일=6
        return today - offsetFromMonday
    }
    fun weekStreak(i: Int): Boolean = studyDays.contains(mondayIndex() + i)
    val weekAchieved: Int get() = (0..6).count { weekStreak(it) }
    // 요일 원을 눌러 학습 여부 수동 토글(실제 studyDays 갱신).
    fun toggleStudyDay(i: Int) {
        val day = mondayIndex() + i
        if (studyDays.contains(day)) studyDays.remove(day) else studyDays.add(day)
        persistStudyDays()
    }

    // ---- 최근 이용 ----
    val recent = mutableStateListOf<RecentEntry>().also { list ->
        prefs.getString("recent", "")?.split("\n")
            ?.mapNotNull { row ->
                val idx = row.lastIndexOf('|')
                if (idx <= 0) null else {
                    val t = row.substring(0, idx)
                    val ms = row.substring(idx + 1).toLongOrNull() ?: return@mapNotNull null
                    RecentEntry(t, ms)
                }
            }?.let { list.addAll(it) }
    }
    private fun persistRecent() {
        prefs.edit().putString(
            "recent",
            recent.joinToString("\n") { "${it.title}|${it.timeMillis}" }
        ).apply()
    }
    fun addRecent(title: String) {
        recent.removeAll { it.title == title }         // 같은 항목은 최신으로 갱신
        recent.add(0, RecentEntry(title, System.currentTimeMillis()))
        while (recent.size > 20) recent.removeAt(recent.size - 1)
        persistRecent()
    }

    // ---- 오답노트(건너뛴/틀린 단어 라벨) ----
    val wrongLabels = mutableStateListOf<String>().also { list ->
        prefs.getString("wrong", "")?.split(",")
            ?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?.let { list.addAll(it) }
    }
    private fun persistWrong() {
        prefs.edit().putString("wrong", wrongLabels.joinToString(",")).apply()
    }
    fun addWrong(label: String) {
        if (!wrongLabels.contains(label)) { wrongLabels.add(label); persistWrong() }
    }
    fun removeWrong(label: String) {
        if (wrongLabels.remove(label)) persistWrong()
    }
    fun clearWrong() { wrongLabels.clear(); persistWrong() }

    // ---- 진행 기록 API ----
    fun recordWordLearned(confidence: Float) {
        learnedWordsCount += 1
        xp += 12
        accSum += (confidence.coerceIn(0f, 1f) * 100f)
        accCount += 1
        markStudiedToday()
    }

    fun onLessonFinished(title: String) {
        completedLessonsCount += 1
        xp += 20
        addRecent(title)
        markStudiedToday()
    }

    // 게임 결과 기록(점수 갱신 + XP + 최근 이용).
    fun recordGameResult(title: String, score: Int = 0, xpGain: Int = 20) {
        if (score > bestScoreValue) bestScoreValue = score
        xp += xpGain
        addRecent(title)
        markStudiedToday()
    }
}
