package com.example.slingo

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.Image
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import coil.compose.AsyncImage
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.*
import androidx.compose.ui.zIndex
import com.example.slingo.ui.theme.SLingoTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Notifier.ensureChannel(this)
        setContent {
            val context = LocalContext.current
            // 앱 전역 영속 상태(설치 후 최초 1회 생성, 이후 재구성에도 유지)
            val appState = remember {
                ProfileData(context.getSharedPreferences("slingo_prefs", android.content.Context.MODE_PRIVATE))
            }
            // 알림 권한(Android 13+): 알림 설정이 켜져 있으면 요청. 토글을 켜는 순간에도 재요청.
            val notifPermLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { }
            LaunchedEffect(appState.notifications) {
                if (appState.notifications && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val granted = ContextCompat.checkSelfPermission(
                        context, Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!granted) notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            val palette = if (appState.darkMode) DarkPalette else LightPalette
            val baseDensity = LocalDensity.current
            SLingoTheme(darkTheme = appState.darkMode, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalAppState provides appState,
                    LocalAppPalette provides palette,
                    // 손쉬운 사용(큰 글씨): 앱 전역 폰트 배율 확대
                    LocalDensity provides Density(
                        density = baseDensity.density,
                        fontScale = if (appState.accessibility) 1.15f else 1.0f
                    )
                ) {
                    MainScreen()
                }
            }
        }
    }

    // 앱이 백그라운드로 가면(사용자가 앱을 닫거나 홈으로 나가면) 학습 리마인더 알림을 띄운다.
    // 화면 회전 등 구성 변경으로 인한 재생성 때는 제외한다.
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            Notifier.notifyComeBack(this)
        }
    }
}

enum class Screen {
    Home, Learning, Game, Profile, ProfileSettings, RecentlyUsed, WordLearning, LevelLearning, SentencePractice, WordFishing, Simulation, WrongNote, SignLearn
}

// 티어 앰블럼 정의 (스크린샷 기준 6단계)
data class TierEmblem(
    val label: String,
    val letter: String,
    val ring: Color,
    val bg: Color,
    val text: Color
)

val TIER_EMBLEMS = listOf(
    TierEmblem("Beg", "B", Color(0xFFB0AEA6), Color(0xFFECEAE3), Color(0xFF7A7873)),
    TierEmblem("Learner", "L", Color(0xFF3E9E77), Color(0xFFD9EFE4), Color(0xFF2E7D5B)),
    TierEmblem("Speaker", "S", Color(0xFF5B9BE0), Color(0xFFDCEBFB), Color(0xFF3B7CC4)),
    TierEmblem("Talker", "T", Color(0xFF1C2246), Color(0xFFDAD9F0), Color(0xFF2A2F5A)),
    TierEmblem("Thinker", "Th", Color(0xFFC85A2E), Color(0xFFF3D9CC), Color(0xFFB04A22)),
    TierEmblem("Master", "M", Color(0xFFE0B84B), Color(0xFFF7EBC9), Color(0xFF8A6A20))
)

fun tierEmblemFor(tier: String): TierEmblem =
    TIER_EMBLEMS.find { it.label == tier } ?: TIER_EMBLEMS[3]

// 프로필/설정/홈이 공유하는 영속 상태(ProfileData)는 AppState.kt 에 정의되어 있고,
// LocalAppState CompositionLocal 로 앱 전역에 제공된다.

// ===== 오늘의 단어 학습 =====
// 학습에 쓰이는 단어. label 은 수어 인식 모델이 아는 12개 라벨과 1:1 대응,
// prompt 는 화면에 보여줄 제시 단어, category 는 부제.
data class WordItem(val label: String, val prompt: String, val category: String)

// 기초 단어장(11개)
val WORD_BANK = listOf(
    WordItem("안녕", "안녕하세요", "기초 - 인사말"),
    WordItem("고마워", "고마워요", "기초 - 인사말"),
    WordItem("사랑", "사랑해요", "기초 - 감정"),
    WordItem("피곤하다", "피곤해요", "기초 - 감정"),
    WordItem("엄마", "엄마", "기초 - 가족"),
    WordItem("나", "나", "기초 - 대명사"),
    WordItem("너", "너", "기초 - 대명사"),
    WordItem("먹다", "먹다", "기초 - 동사"),
    WordItem("주다", "주다", "기초 - 동사"),
    WordItem("가다", "가다", "기초 - 동사"),
    WordItem("학교", "학교", "기초 - 장소"),
)

// ===== 수어 영상 매핑 =====
// "수어 익히기" 화면에서 각 단어(라벨)에 대응하는 아바타 수어 영상(res/raw)의 리소스 이름.
// 인식 라벨 꼬임 방지를 위해 파일명은 영어로 지어 두었다(안녕→hello 등).
val WORD_VIDEO: Map<String, String> = mapOf(
    // 기초 단어
    "안녕" to "hello",
    "고마워" to "thank",
    "사랑" to "love",
    "피곤하다" to "tired",
    "엄마" to "mom",
    "나" to "me",
    "너" to "you",
    "먹다" to "eat",
    "주다" to "give",
    "가다" to "go",
    "학교" to "school",
    // 명사 단어 (도움은 영상 파일이 '돕다.mp4' → help)
    "사람" to "person",
    "시간" to "time",
    "친구" to "friend",
    "가족" to "family",
    "마음" to "mind",
    "집" to "house",
    "물" to "water",
    "도움" to "help",
    "약속" to "promise",
    "선물" to "gift",
    "오늘" to "today",
    // 동사 단어
    "듣다" to "listen",
    "마시다" to "drink",
    "말하다" to "speak",
    "보다" to "see",
    "싶다" to "want",
    "쓰다" to "write",
    "오다" to "come",
    "일어나다" to "wakeup",
    "읽다" to "read",
    "자다" to "sleep",
)

fun wordVideoName(label: String): String? = WORD_VIDEO[label]

// 이번에 추가된 명사 12개. 모델이 인식하는 라벨과 1:1 대응(assets 라벨 24개 중 명사군).
val NOUN_BANK = listOf(
    WordItem("사람", "사람", "명사 - 사람"),
    WordItem("시간", "시간", "명사 - 시간"),
    WordItem("친구", "친구", "명사 - 관계"),
    WordItem("가족", "가족", "명사 - 관계"),
    WordItem("마음", "마음", "명사 - 감정"),
    WordItem("집", "집", "명사 - 장소"),
    WordItem("물", "물", "명사 - 사물"),
    WordItem("도움", "도움", "명사 - 행동"),
    WordItem("약속", "약속", "명사 - 행동"),
    WordItem("선물", "선물", "명사 - 사물"),
    WordItem("오늘", "오늘", "명사 - 시간"),
)

// 모델이 인식하는 동사 10개. 1:1 대응(assets 라벨 34개 중 동사군).
val VERB_BANK = listOf(
    WordItem("오다", "오다", "동사 - 이동"),
    WordItem("자다", "자다", "동사 - 일상"),
    WordItem("일어나다", "일어나다", "동사 - 일상"),
    WordItem("보다", "보다", "동사 - 감각"),
    WordItem("듣다", "듣다", "동사 - 감각"),
    WordItem("마시다", "마시다", "동사 - 일상"),
    WordItem("말하다", "말하다", "동사 - 소통"),
    WordItem("쓰다", "쓰다", "동사 - 활동"),
    WordItem("읽다", "읽다", "동사 - 활동"),
    WordItem("싶다", "싶다", "동사 - 표현"),
)

// 선택 가능한 학습 세트 크기
val LEARNING_SET_SIZES = listOf(6, 16, 32)

// ===== 난이도별 학습 =====
// 정해진 단어 묶음(세트)을 학습한다. 난이도/주제별 단어장을 세트로 제공.
data class WordSet(val name: String, val description: String, val words: List<WordItem>)

val WORD_SETS = listOf(
    WordSet("기초 단어장", "기본이 되는 11개 단어 익히기", WORD_BANK),
    WordSet("명사 단어장", "일상에서 자주 쓰는 명사 11개 익히기", NOUN_BANK),
    WordSet("동사 단어장", "자주 쓰는 동작 동사 10개 익히기", VERB_BANK),
)

// 모든 단어장을 합친 "전체" 세트(중복 라벨 제거). 전체 단어에서 원하는 단어만 골라 학습할 때 사용.
val ALL_WORDS_SET = WordSet(
    "전체 단어",
    "모든 단어에서 원하는 것만 골라 학습",
    (WORD_BANK + NOUN_BANK + VERB_BANK).distinctBy { it.label }
)

// 세트 선택 화면에 노출할 목록: 전체 단어 + 각 단어장
val CHOOSER_SETS = listOf(ALL_WORDS_SET) + WORD_SETS

// ===== 문장 연습 =====
// 문장을 어절 단위로 쪼갠 토큰. display 는 화면에 보이는 어절(예: "엄마를"),
// label 은 그 어절의 어원에 해당하는 수어 라벨(예: "엄마"). label 은 모델이 아는 12개 중 하나.
data class SentenceToken(val display: String, val label: String)

// 연습 문장. tokens 를 순서대로 수어로 구사하면 문장 완성.
data class PracticeSentence(val text: String, val tokens: List<SentenceToken>)

// 현재 데이터셋(12개 라벨)으로 구사 가능한 문장 목록.
val PRACTICE_SENTENCES = listOf(
    PracticeSentence("나는 엄마를 사랑해", listOf(
        SentenceToken("나는", "나"), SentenceToken("엄마를", "엄마"), SentenceToken("사랑해", "사랑"))),
    PracticeSentence("나는 학교에 가.", listOf(
        SentenceToken("나는", "나"), SentenceToken("학교에", "학교"), SentenceToken("가.", "가다"))),
    PracticeSentence("너는 학교에 가?", listOf(
        SentenceToken("너는", "너"), SentenceToken("학교에", "학교"), SentenceToken("가?", "가다"))),
    PracticeSentence("엄마, 안녕.", listOf(
        SentenceToken("엄마,", "엄마"), SentenceToken("안녕.", "안녕"))),
    PracticeSentence("나 피곤해.", listOf(
        SentenceToken("나", "나"), SentenceToken("피곤해.", "피곤하다"))),
    PracticeSentence("너 피곤해?", listOf(
        SentenceToken("너", "너"), SentenceToken("피곤해?", "피곤하다"))),
    PracticeSentence("사랑해, 엄마.", listOf(
        SentenceToken("사랑해,", "사랑"), SentenceToken("엄마.", "엄마"))),
    PracticeSentence("나는 너를 사랑해.", listOf(
        SentenceToken("나는", "나"), SentenceToken("너를", "너"), SentenceToken("사랑해.", "사랑"))),
    PracticeSentence("고마워, 엄마.", listOf(
        SentenceToken("고마워,", "고마워"), SentenceToken("엄마.", "엄마"))),
    PracticeSentence("고마워, 너.", listOf(
        SentenceToken("고마워,", "고마워"), SentenceToken("너.", "너"))),
    PracticeSentence("엄마는 나를 사랑해.", listOf(
        SentenceToken("엄마는", "엄마"), SentenceToken("나를", "나"), SentenceToken("사랑해.", "사랑"))),
)

// 오늘의 단어 학습 세션 상태.
// 화면(WordLearningScreen) 밖 상위(MainScreen)에서 보관하므로 일시정지 후 화면을
// 벗어나도 진행 상황이 유지되고, 다시 시작하면 이어서 할 수 있다.
class LearningSession {
    var setSize by mutableStateOf(0)             // 0 = 아직 세트 미선택
    val queue = mutableStateListOf<WordItem>()   // 남은 단어(맨 앞이 현재 단어)
    var completed by mutableStateOf(0)           // 실제 완료(정답 제출) 개수 — 건너뛰기는 제외
    var skips by mutableStateOf(0)               // 건너뛴 횟수(결과창 표시용)
    var inProgress by mutableStateOf(false)      // 진행 중(일시정지 포함) 세션 존재 여부
    var finished by mutableStateOf(false)        // 세트 완료 → 결과창

    // 아직 세트를 안 골랐으면 기본 26 기준으로 0/26 처럼 표시
    val total: Int get() = if (setSize > 0) setSize else 26
    val progress: Float get() = if (total > 0) (completed.toFloat() / total).coerceIn(0f, 1f) else 0f
    val current: WordItem? get() = queue.firstOrNull()

    // 세트 시작: 전체 단어를 섞은 풀에서 채운다(중복 최소화).
    fun start(size: Int) {
        setSize = size
        queue.clear()
        val pool = ALL_WORDS_SET.words.shuffled()
        for (i in 0 until size) queue.add(pool[i % pool.size])
        completed = 0
        skips = 0
        finished = false
        inProgress = true
    }

    // 지정한 단어 목록으로 세트 시작 (난이도별 학습 등에서 사용).
    fun startWithWords(words: List<WordItem>) {
        setSize = words.size
        queue.clear()
        queue.addAll(words)
        completed = 0
        skips = 0
        finished = false
        inProgress = true
    }

    // 정답 제출 → 현재 단어 완료 처리 후 다음 단어로. 세트를 다 돌면 결과창.
    fun submit() {
        if (queue.isNotEmpty()) {
            completed++
            queue.removeAt(0)
            if (queue.isEmpty()) finished = true
        }
    }

    // 건너뛰기 → 현재 단어를 맨 뒤로 보낸다(카운트하지 않음, 한 바퀴 돌고 마지막에 다시 등장).
    fun skip() {
        if (queue.size > 1) {
            val w = queue.removeAt(0)
            queue.add(w)
            skips++
        }
    }

    // 건너뛰고 세트에서 제거(오답노트로 보낼 때 사용). 스킵만으로도 세트를 끝낼 수 있다.
    fun skipOut() {
        if (queue.isNotEmpty()) {
            queue.removeAt(0)
            skips++
            if (queue.isEmpty()) finished = true
        }
    }

    // 결과 확인 후 세션 초기화(다음 시작 때 세트 선택부터)
    fun reset() {
        setSize = 0
        queue.clear()
        completed = 0
        skips = 0
        inProgress = false
        finished = false
    }
}

// 문장 연습 세션 상태. 문장을 하나씩 진행하며, 각 문장 안에서 어절(토큰) 단위로 넘어간다.
// 화면 밖 상위(MainScreen)에서 보관하므로 나갔다 들어와도 진행이 유지된다.
class SentenceSession {
    var index by mutableStateOf(0)          // 현재 문장 인덱스
    var tokenIndex by mutableStateOf(0)     // 현재 문장 안에서 수행 중인 어절 인덱스
    var inProgress by mutableStateOf(false) // 진행 중 세션 존재 여부
    var finished by mutableStateOf(false)   // 모든 문장 완료 → 결과창

    val total: Int get() = PRACTICE_SENTENCES.size
    val current: PracticeSentence? get() = PRACTICE_SENTENCES.getOrNull(index)
    val currentToken: SentenceToken? get() = current?.tokens?.getOrNull(tokenIndex)

    fun start() {
        index = 0
        tokenIndex = 0
        finished = false
        inProgress = true
    }

    // 현재 어절 인식 성공 → 다음 어절로. 문장의 마지막 어절이면 다음 문장으로.
    // 마지막 문장의 마지막 어절이면 세션 완료.
    fun advanceToken() {
        val sent = current ?: return
        if (tokenIndex < sent.tokens.size - 1) {
            tokenIndex++
        } else if (index < PRACTICE_SENTENCES.size - 1) {
            index++
            tokenIndex = 0
        } else {
            finished = true
        }
    }

    // 이 문장을 건너뛰고 다음 문장 처음부터.
    fun skipSentence() {
        if (index < PRACTICE_SENTENCES.size - 1) {
            index++
            tokenIndex = 0
        } else {
            finished = true
        }
    }

    fun reset() {
        index = 0
        tokenIndex = 0
        inProgress = false
        finished = false
    }
}

@Composable
fun MainScreen() {
    // 상태 관리를 더 명시적으로 변경
    var currentScreen by remember { mutableStateOf(Screen.Home) }
    // 프로필/설정/홈이 함께 공유하는 영속 상태 (앱 전역 CompositionLocal 로 제공됨)
    val profileData = LocalAppState.current
    val palette = LocalAppPalette.current
    // 오늘의 단어 학습 세션 (홈/학습/학습창이 공유, 일시정지·이어하기 지원)
    val learningSession = remember { LearningSession() }
    // 난이도별 학습 세션 (오늘의 단어와 독립적으로 진행)
    val levelSession = remember { LearningSession() }
    // 문장 연습 세션
    val sentenceSession = remember { SentenceSession() }
    // 단어 낚시 게임 상태 (게임 화면 밖에서 보관 → 일시정지 후 나가도 유지)
    val wordFishingGame = remember { WordFishingGame() }
    // 학교생활 스토리 RPG(시뮬레이션) 진행 상태
    val simulationQuest = remember { SimulationQuest() }
    // 오답노트 복습 세션
    val wrongNoteSession = remember { LearningSession() }

    // 최근 이용 항목 제목 → 이동할 화면 매핑(공통)
    fun openRecent(title: String) {
        currentScreen = when {
            title.contains("낚시") -> Screen.WordFishing
            title.contains("시뮬") -> Screen.Game   // 시뮬레이션 보류 → 게임 메뉴로 안내
            title.contains("오답") -> Screen.WrongNote
            title.contains("문장") -> Screen.SentencePractice
            title.contains("난이도") || title.contains("Class") -> Screen.LevelLearning
            title.contains("단어") -> Screen.WordLearning
            else -> Screen.Learning
        }
    }

    Scaffold(
        bottomBar = { 
            // zIndex를 주어 터치 이벤트가 다른 레이어에 가려지지 않도록 보장
            Box(modifier = Modifier.zIndex(1f)) {
                BottomNavigationBar(
                    currentScreen = currentScreen,
                    onScreenSelected = { nextScreen -> 
                        currentScreen = nextScreen 
                    }
                )
            }
        },
        containerColor = palette.screen
    ) { innerPadding ->
        // 하단 패딩을 확실하게 분리하기 위해 Column과 Spacer 사용
        Column(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
            ) {
                // 태블릿(16:10 등 넓은 화면)에서 폰용 레이아웃이 과도하게 늘어나지 않도록
                // 콘텐츠 최대 폭을 제한하고 가운데 정렬한다. 폰에서는 그대로 꽉 찬다.
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxHeight()
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                ) {
                AnimatedContent(
                    targetState = currentScreen,
                    transitionSpec = {
                        fadeIn() togetherWith fadeOut()
                    },
                    label = "ScreenTransition"
                ) { screen ->
                    when (screen) {
                        Screen.Home -> HomeScreen(
                            session = learningSession,
                            profile = profileData,
                            onStartLearningClick = { currentScreen = Screen.Learning },
                            onViewAllRecentClick = { currentScreen = Screen.RecentlyUsed },
                            onOpenRecent = { openRecent(it) },
                            onOpenWrongNote = { currentScreen = Screen.WrongNote },
                            onOpenWordFishing = { currentScreen = Screen.WordFishing },
                            // 시뮬레이션은 개발 보류 → 게임 메뉴('준비 중')로 안내(롤플레잉과 동일)
                            onOpenSimulation = { currentScreen = Screen.Game },
                            onOpenRolePlay = { currentScreen = Screen.Game }
                        )
                        Screen.Learning -> LearningScreen(
                            session = learningSession,
                            onBackClick = { currentScreen = Screen.Home },
                            onStartToday = { currentScreen = Screen.WordLearning },
                            onStartLevel = { currentScreen = Screen.LevelLearning },
                            onStartSentence = { currentScreen = Screen.SentencePractice }
                        )
                        Screen.WordLearning -> WordLearningScreen(
                            session = learningSession,
                            onExit = { currentScreen = Screen.Learning }
                        )
                        Screen.LevelLearning -> LevelLearningScreen(
                            session = levelSession,
                            onExit = { currentScreen = Screen.Learning }
                        )
                        Screen.SentencePractice -> SentencePracticeScreen(
                            session = sentenceSession,
                            onExit = { currentScreen = Screen.Learning }
                        )
                        Screen.RecentlyUsed -> RecentlyUsedScreen(
                            onBackClick = { currentScreen = Screen.Home },
                            onOpenRecent = { openRecent(it) }
                        )
                        Screen.Game -> GameScreen(
                            onBackClick = { currentScreen = Screen.Home },
                            onStartWordFishing = { currentScreen = Screen.WordFishing }
                        )
                        Screen.WordFishing -> WordFishingScreen(
                            game = wordFishingGame,
                            onExit = { currentScreen = Screen.Game }
                        )
                        Screen.Simulation -> SimulationScreen(
                            quest = simulationQuest,
                            onExit = { currentScreen = Screen.Game }
                        )
                        Screen.WrongNote -> WrongNoteScreen(
                            session = wrongNoteSession,
                            onExit = { currentScreen = Screen.Home }
                        )
                        Screen.SignLearn -> SignLearnScreen(
                            onBackClick = { currentScreen = Screen.Home }
                        )
                        Screen.Profile -> ProfileScreen(
                            profile = profileData,
                            onSettingsClick = { currentScreen = Screen.ProfileSettings },
                            onBackClick = { currentScreen = Screen.Home }
                        )
                        Screen.ProfileSettings -> ProfileSettingsScreen(
                            profile = profileData,
                            onBackClick = { currentScreen = Screen.Profile }
                        )
                    }
                }
                }
            }
            // 네비게이션 바 높이만큼 정확하게 여백 확보
            Spacer(modifier = Modifier.height(innerPadding.calculateBottomPadding()))
        }
    }
}

@Composable
fun HomeScreen(
    session: LearningSession,
    profile: ProfileData,
    onStartLearningClick: () -> Unit,
    onViewAllRecentClick: () -> Unit = {},
    onOpenRecent: (String) -> Unit = {},
    onOpenWrongNote: () -> Unit = {},
    onOpenWordFishing: () -> Unit = {},
    onOpenSimulation: () -> Unit = {},
    onOpenRolePlay: () -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        ProfileHeader(profile = profile)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp)
        ) {
            TodayLearningCard(session = session, onClick = onStartLearningClick)
            WrongNoteCard(profile = profile, onClick = onOpenWrongNote)
            RecentActivitySection(
                profile = profile,
                onViewAllClick = onViewAllRecentClick,
                onOpenRecent = onOpenRecent
            )
            MiniGameSection(
                onOpenWordFishing = onOpenWordFishing,
                onOpenSimulation = onOpenSimulation,
                onOpenRolePlay = onOpenRolePlay
            )
        }
    }
}

// 오답노트 요약 카드 (건너뛴/틀린 단어 복습 진입점)
@Composable
fun WrongNoteCard(profile: ProfileData, onClick: () -> Unit) {
    val pal = LocalAppPalette.current
    val count = profile.wrongLabels.size
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = pal.card),
        shape = RoundedCornerShape(24.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(Color(0xFFE0F2E9), RoundedCornerShape(14.dp))
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column {
                    Text("오답노트", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = pal.textPrimary)
                    Text(
                        if (count > 0) "복습할 단어 ${count}개" else "복습할 단어가 없어요",
                        fontSize = 14.sp, color = pal.textSecondary
                    )
                }
            }
            Surface(
                color = if (count > 0) Color(0xFF43A047) else pal.chip,
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(
                    if (count > 0) "복습" else "완료",
                    color = if (count > 0) Color.White else pal.textSecondary,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    fontWeight = FontWeight.Bold, fontSize = 14.sp
                )
            }
        }
    }
}

@Composable
fun ProfileHeader(profile: ProfileData) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = Color(0xFF4A3AFF),
                shape = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)
            )
            .statusBarsPadding()
            .padding(top = 24.dp, start = 24.dp, end = 24.dp, bottom = 32.dp)
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // 설정에서 고른 앰블럼/사진을 그대로 표시
                    ProfileAvatar(profile = profile, size = 56.dp)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(text = profile.name, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(text = "${profile.tier} - ${profile.currentXp} XP", color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp)
                    }
                }
                Surface(
                    color = Color.White.copy(alpha = 0.2f),
                    shape = RoundedCornerShape(16.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = "${profile.streakDays}일 연속",
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(text = "다음 티어까지", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Text(text = "${profile.currentXp} / ${profile.targetXp} XP", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
            Spacer(modifier = Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { profile.xpProgress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp),
                color = Color(0xFF8CE765),
                trackColor = Color.White.copy(alpha = 0.3f),
                strokeCap = StrokeCap.Round
            )
        }
    }
}

@Composable
fun TodayLearningCard(session: LearningSession, onClick: () -> Unit) {
    val pal = LocalAppPalette.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = pal.card),
        shape = RoundedCornerShape(24.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val remaining = (session.total - session.completed).coerceAtLeast(0)
            Column {
                Text(text = "오늘의 단어 학습", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = pal.textPrimary)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "${session.completed}/${session.total} 완료 - ${remaining}개 남음",
                    fontSize = 14.sp,
                    color = pal.textSecondary
                )
            }
            Button(
                onClick = onClick,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4A3AFF)),
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)
            ) {
                Text(
                    text = if (session.inProgress) "이어서" else "시작하기",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }
    }
}

@Composable
fun RecentActivitySection(
    profile: ProfileData,
    onViewAllClick: () -> Unit = {},
    onOpenRecent: (String) -> Unit = {}
) {
    val pal = LocalAppPalette.current
    val now = System.currentTimeMillis()
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "최근 이용", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = pal.textPrimary)
            Text(
                text = "전체 보기",
                fontSize = 14.sp,
                color = pal.textSecondary,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onViewAllClick)
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        if (profile.recent.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = pal.card),
                shape = RoundedCornerShape(18.dp)
            ) {
                Text(
                    "아직 이용 기록이 없어요. 학습이나 게임을 시작해 보세요!",
                    color = pal.textSecondary,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(20.dp)
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val modifier = Modifier.weight(1f)
                profile.recent.take(3).forEach { item ->
                    RecentItemCard(
                        title = item.title,
                        time = relativeTime(item.timeMillis, now),
                        boxColor = recentBoxColor(item.title),
                        modifier = modifier,
                        onClick = { onOpenRecent(item.title) }
                    )
                }
                // 3개 미만이면 빈 칸으로 폭 유지
                repeat(3 - profile.recent.take(3).size) { Spacer(modifier = Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
fun RecentItemCard(
    title: String,
    time: String,
    boxColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {}
) {
    val pal = LocalAppPalette.current
    Card(
        modifier = modifier.clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = pal.card),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.2f)
                    .background(boxColor, shape = RoundedCornerShape(14.dp))
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = pal.textPrimary, maxLines = 1)
            Text(text = time, fontSize = 11.sp, color = pal.textSecondary)
        }
    }
}

@Composable
fun RecentlyUsedScreen(onBackClick: () -> Unit, onOpenRecent: (String) -> Unit = {}) {
    val profile = LocalAppState.current
    val pal = LocalAppPalette.current
    val now = System.currentTimeMillis()
    Column(modifier = Modifier.fillMaxSize()) {
        // 헤더 영역 (다른 화면과 동일한 디자인 시스템 유지)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = Color(0xFF4A3AFF),
                    shape = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)
                )
                .statusBarsPadding()
                .padding(top = 24.dp, start = 16.dp, end = 16.dp, bottom = 32.dp)
        ) {
            Column {
                TextButton(onClick = onBackClick) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = Color.White)
                        Text("홈", color = Color.White, fontSize = 16.sp)
                    }
                }
                Column(modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text("최근 이용", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Text("최근에 학습한 항목들을 모아봤어요", color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp)
                }
            }
        }

        if (profile.recent.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("아직 이용 기록이 없어요", color = pal.textSecondary, fontSize = 15.sp)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(vertical = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(profile.recent) { item ->
                    RecentItemCard(
                        title = item.title,
                        time = relativeTime(item.timeMillis, now),
                        boxColor = recentBoxColor(item.title),
                        onClick = { onOpenRecent(item.title) }
                    )
                }
            }
        }
    }
}

@Composable
fun MiniGameSection(
    onOpenWordFishing: () -> Unit = {},
    onOpenSimulation: () -> Unit = {},
    onOpenRolePlay: () -> Unit = {}
) {
    val pal = LocalAppPalette.current
    Column {
        Text(text = "미니게임", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = pal.textPrimary)
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val modifier = Modifier.weight(1f)
            GameCard(title = "단어 낚시", containerColor = Color(0xFF4A3AFF), innerBoxColor = Color(0xFF9FA8DA), modifier = modifier, onClick = onOpenWordFishing)
            GameCard(title = "시뮬레이션", containerColor = Color(0xFFED744D), innerBoxColor = Color(0xFFF5BDAF), modifier = modifier, onClick = onOpenSimulation)
            GameCard(title = "롤플레잉", containerColor = Color(0xFF43A047), innerBoxColor = Color(0xFFA5D6A7), modifier = modifier, onClick = onOpenRolePlay)
        }
    }
}

@Composable
fun GameCard(
    title: String,
    containerColor: Color,
    innerBoxColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {}
) {
    Card(
        modifier = modifier.clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.2f)
                    .background(innerBoxColor, shape = RoundedCornerShape(14.dp))
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }
    }
}

@Composable
fun LearningScreen(
    session: LearningSession,
    onBackClick: () -> Unit,
    onStartToday: () -> Unit = {},
    onStartLevel: () -> Unit = {},
    onStartSentence: () -> Unit = {}
) {
    // 선택된 카테고리를 관리하는 상태 추가 (초기값: 오늘의 단어)
    var selectedCategory by remember { mutableStateOf("오늘의 단어") }

    val app = LocalAppState.current
    // "오늘의 단어" 카드로 진입 즉시 포커스(파란 박스 강조)를 이동시키기 위한 FocusRequester
    val todayWordFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // 화면이 열리자마자 오늘의 단어 카드로 포커스 이동
        selectedCategory = "오늘의 단어"
        todayWordFocusRequester.requestFocus()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = Color(0xFF4A3AFF),
                    shape = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)
                )
                .statusBarsPadding()
                .padding(top = 24.dp, start = 16.dp, end = 16.dp, bottom = 32.dp)
        ) {
            Column {
                TextButton(onClick = onBackClick) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = Color.White)
                        Text("홈", color = Color.White, fontSize = 16.sp)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Column {
                        Text("학습", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "오늘의 목표 ${session.completed}/${session.total} 완료",
                            color = Color.White.copy(alpha = 0.8f),
                            fontSize = 14.sp
                        )
                    }
                    Surface(
                        color = Color.White.copy(alpha = 0.2f),
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.3f))
                    ) {
                        Text(
                            "연속학습 ${app.streakCount}일차",
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // 오늘의 단어 카드
            LearningCategoryCard(
                title = "오늘의 단어",
                subtitle = if (session.inProgress)
                    "이어서 학습 (${session.completed}/${session.total} 완료)"
                else
                    "하루 딱 \"3분\"으로 수어 마스터",
                iconColor = Color(0xFF9FA8DA).copy(alpha = 0.5f),
                isSelected = selectedCategory == "오늘의 단어",
                onClick = { selectedCategory = "오늘의 단어" },
                isHighlightCard = true,
                focusRequester = todayWordFocusRequester,
                onStart = onStartToday,
                startLabel = if (session.inProgress) "이어서 학습" else "시작하기"
            )

            // 난이도별 학습 카드
            LearningCategoryCard(
                title = "난이도별 학습",
                subtitle = "단어 세트로 차근차근",
                iconColor = Color(0xFFE3E0FF),
                isSelected = selectedCategory == "난이도별 학습",
                onClick = { selectedCategory = "난이도별 학습" },
                onStart = onStartLevel
            )

            // 문장 연습 카드
            LearningCategoryCard(
                title = "문장 연습",
                subtitle = "어절을 이어 문장 완성하기",
                iconColor = Color(0xFFE0F2E9),
                isSelected = selectedCategory == "문장 연습",
                onClick = { selectedCategory = "문장 연습" },
                onStart = onStartSentence
            )
        }
    }
}

@Composable
fun LearningCategoryCard(
    title: String,
    subtitle: String,
    iconColor: Color,
    isSelected: Boolean = false,
    onClick: () -> Unit = {},
    isHighlightCard: Boolean = false,
    focusRequester: FocusRequester? = null,
    onStart: () -> Unit = {},
    startLabel: String = "시작하기"
) {
    // 크기 애니메이션 설정
    val scale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (isSelected) 1.03f else 1.0f,
        label = "ScaleAnimation"
    )

    // 하이라이트 카드에만 포커스 요청자를 연결 (진입 시 파란 박스 포커스 이동)
    val focusModifier = if (focusRequester != null) {
        Modifier
            .focusRequester(focusRequester)
            .focusable()
    } else Modifier

    Card(
        modifier = Modifier
            .fillMaxWidth()
            // 고정 높이 대신 '최소 높이'로 두어, 큰 글씨/넓은 화면(태블릿)에서도 카드가
            // 필요한 만큼 늘어나 시작하기 버튼이 작아지거나 잘리지 않게 한다.
            .heightIn(min = ((if (isSelected) 210 else 140) * LocalDensity.current.fontScale).dp)
            .graphicsLayer(scaleX = scale, scaleY = scale)
            // 선택(포커스) 상태일 때 파란 강조 테두리 표시
            .then(
                if (isSelected) Modifier.border(
                    width = 3.dp,
                    color = Color(0xFF8CE765),
                    shape = RoundedCornerShape(24.dp)
                ) else Modifier
            )
            .then(focusModifier),
        onClick = onClick,
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) Color(0xFF4A3AFF) else Color.White
        ),
        shape = RoundedCornerShape(24.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isSelected) 8.dp else 2.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Bottom
        ) {
            Box(
                modifier = Modifier
                    .size(if (isSelected) 56.dp else 48.dp)
                    .background(
                        if (isSelected) Color.White.copy(alpha = 0.3f) else iconColor,
                        shape = RoundedCornerShape(16.dp)
                    )
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                title,
                color = if (isSelected) Color.White else Color.Black,
                fontSize = if (isSelected) 20.sp else 18.sp,
                fontWeight = FontWeight.Bold
            )
            // 하이라이트(선택) 되어 있을 때만 설명 + 시작하기 버튼 표시
            if (isSelected) {
                Text(
                    subtitle,
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 14.sp
                )
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = onStart,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White),
                    shape = RoundedCornerShape(14.dp),
                    // 최소 크기를 고정해 좁은/넓은 화면 어디서도 버튼이 작아지지 않게 한다.
                    modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 28.dp, vertical = 12.dp)
                ) {
                    Text(startLabel, color = Color(0xFF4A3AFF), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            }
        }
    }
}

// 오늘의 단어 학습 진입점. 세션 상태에 따라 세트선택 → 학습 → 결과 순으로 전환한다.
@Composable
fun WordLearningScreen(session: LearningSession, onExit: () -> Unit) {
    val app = LocalAppState.current
    // 세트 완료 시 1회 기록(완료 학습 수 +1, XP, 최근 이용)
    LaunchedEffect(session.finished) {
        if (session.finished) app.onLessonFinished("오늘의 단어 학습")
    }
    when {
        // 세트를 다 돌면 결과창
        session.finished -> LearningResultView(
            session = session,
            onDone = { session.reset(); onExit() },
            onRestart = { session.reset() }
        )
        // 진행 중(이어하기 포함)이면 학습창
        session.inProgress -> LearningActiveView(
            session = session,
            onPause = onExit,  // 일시정지: 진행 상태를 유지한 채 화면만 벗어남
            onWordCompleted = { _, conf -> app.recordWordLearned(conf) },
            onWordSkipped = { app.addWrong(it.label) }  // 건너뛴 단어 → 오답노트
        )
        // 그 외에는 세트 크기 선택
        else -> SetChooserView(
            session = session,
            onExit = onExit
        )
    }
}

// ===== 1) 세트 크기 선택 =====
@Composable
private fun SetChooserView(session: LearningSession, onExit: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = Color(0xFF4A3AFF),
                    shape = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)
                )
                .statusBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp)
        ) {
            Column {
                TextButton(onClick = onExit) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = Color.White)
                        Text("학습", color = Color.White, fontSize = 16.sp)
                    }
                }
                Column(modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text("오늘의 단어", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Text("학습할 단어 수를 선택하세요", color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp)
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            val descriptions = mapOf(
                6 to "가볍게 워밍업",
                16 to "적당한 데일리 학습",
                32 to "제대로 마스터하기"
            )
            LEARNING_SET_SIZES.forEach { size ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { session.start(size) },
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    shape = RoundedCornerShape(20.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .background(Color(0xFFEAE7FB), shape = RoundedCornerShape(16.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("$size", color = Color(0xFF4A3AFF), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            }
                            Spacer(modifier = Modifier.width(16.dp))
                            Column {
                                Text("${size}개 단어", color = Color.Black, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                Text(descriptions[size] ?: "", color = Color.Gray, fontSize = 13.sp)
                            }
                        }
                        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color(0xFF4A3AFF))
                    }
                }
            }
        }
    }
}

// ===== 2) 학습 진행 화면 =====
@Composable
private fun LearningActiveView(
    session: LearningSession,
    onPause: () -> Unit,
    title: String = "오늘의 단어",
    // 정답 제출 시(단어, 정확도) / 건너뛰기 시(단어) 콜백 — 통계·오답노트 기록에 사용
    onWordCompleted: (WordItem, Float) -> Unit = { _, _ -> },
    onWordSkipped: (WordItem) -> Unit = {}
) {
    val context = LocalContext.current
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasCameraPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    val current = session.current ?: return
    val targetWord = current.label

    // ===== 실시간 인식 상태 (단어가 바뀌면 자동 리셋: remember 키 = 현재 라벨) =====
    var recognized by remember(targetWord) { mutableStateOf<String?>(null) }
    var recognizedProb by remember(targetWord) { mutableStateOf(0f) }
    var targetConfidence by remember(targetWord) { mutableStateOf(0f) } // 정답 단어 최고 신뢰도
    var solved by remember(targetWord) { mutableStateOf(false) }
    // ===== 반응속도 측정 =====
    // 단어가 제시된 순간부터 정확히 인식(solved)될 때까지 걸린 실제 시간(ms).
    val wordShownAt by remember(targetWord) { mutableStateOf(System.currentTimeMillis()) }
    var reactionMs by remember(targetWord) { mutableStateOf<Long?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        // ===== 상단 헤더 (실제 진행도) =====
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = Color(0xFF4A3AFF),
                    shape = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)
                )
                .statusBarsPadding()
                .padding(start = 16.dp, end = 20.dp, top = 8.dp, bottom = 24.dp)
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onPause) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = Color.White)
                            Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Text(
                        "${session.completed}/${session.total}",
                        color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { session.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .height(10.dp),
                    color = Color(0xFF8CE765),
                    trackColor = Color.White.copy(alpha = 0.3f),
                    strokeCap = StrokeCap.Round
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text("진행도", color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 8.dp))
            }
        }

        // ===== 본문 =====
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("제시 단어", color = Color.Gray, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(modifier = Modifier.height(4.dp))
            Text(current.prompt, color = Color.Black, fontSize = 36.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(4.dp))
            Text(current.category, color = Color.Gray, fontSize = 15.sp)
            Spacer(modifier = Modifier.height(20.dp))

            // 카메라 + 손 랜드마크
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.15f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xFFDCD7CD)),
                contentAlignment = Alignment.Center
            ) {
                if (hasCameraPermission) {
                    SignRecognitionView(
                        modifier = Modifier.fillMaxSize(),
                        targetWord = targetWord,
                        onPrediction = { label, prob ->
                            recognized = label
                            recognizedProb = prob
                            if (label == targetWord && prob > targetConfidence) {
                                targetConfidence = prob
                            }
                            if (label == targetWord && prob >= 0.6f) {
                                // 처음 인식된 순간 한 번만 반응속도 기록
                                if (!solved) reactionMs = System.currentTimeMillis() - wordShownAt
                                solved = true
                            }
                        }
                    )
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("카메라 권한이 필요합니다", color = Color.DarkGray, fontSize = 14.sp)
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4A3AFF)),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("카메라 권한 허용", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(20.dp))

            // 정확도 / XP / 반응속도 3칸
            val accuracyPct = (targetConfidence * 100f).toInt()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StatPill(value = "$accuracyPct%", label = "정확도", modifier = Modifier.weight(1f))
                StatPill(value = if (solved) "+15" else "+0", label = "XP", modifier = Modifier.weight(1f))
                val reactionText = reactionMs?.let { "%.1fs".format(it / 1000f) } ?: "-"
                StatPill(value = reactionText, label = "반응속도", modifier = Modifier.weight(1f))
            }
            Spacer(modifier = Modifier.height(20.dp))

            // 피드백 배너
            val success = solved || (recognized == targetWord && recognizedProb >= 0.6f)
            val bannerBg = if (success) Color(0xFFE0F2E9) else Color(0xFFF5EAD6)
            val bannerBar = if (success) Color(0xFF43A047) else Color(0xFFED9B4D)
            val bannerTitleColor = if (success) Color(0xFF2E7D5B) else Color(0xFF8A5A1B)
            val bannerBodyColor = if (success) Color(0xFF43A047) else Color(0xFFB07A2E)
            val bannerTitle = when {
                success -> "완벽해요!"
                recognized != null -> "인식 중…"
                else -> "손을 화면에 보여주세요"
            }
            val bannerBody = when {
                success -> "'$targetWord' 동작을 정확히 인식했어요."
                recognized != null -> "현재 인식: $recognized (${(recognizedProb * 100f).toInt()}%)"
                else -> "카메라 앞에서 수어 동작을 시작하세요."
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(bannerBg)
                    // 정확히 인식되면(정답) 테두리가 초록색으로 바뀐다.
                    .border(
                        width = 2.dp,
                        color = if (success) Color(0xFF43A047) else Color.Transparent,
                        shape = RoundedCornerShape(16.dp)
                    )
                    .padding(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .width(5.dp)
                            .height(44.dp)
                            .background(bannerBar, shape = RoundedCornerShape(3.dp))
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Column {
                        Text(bannerTitle, color = bannerTitleColor, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text(bannerBody, color = bannerBodyColor, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            Spacer(modifier = Modifier.height(20.dp))

            // 정확도 진행 바
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("정확도", color = Color.Black, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text("$accuracyPct%", color = Color.Black, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { targetConfidence.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp),
                color = Color(0xFF43A047),
                trackColor = Color.LightGray.copy(alpha = 0.4f),
                strokeCap = StrokeCap.Round
            )
            Spacer(modifier = Modifier.height(24.dp))

            // 일시정지 / 건너뛰기 / 정답 제출
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onPause,  // 진행 상황 유지한 채 나가기 → 다시 시작하면 이어서
                    shape = RoundedCornerShape(16.dp),
                    border = androidx.compose.foundation.BorderStroke(1.5.dp, Color(0xFF4A3AFF)),
                    contentPadding = PaddingValues(vertical = 16.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("일시정지", color = Color(0xFF4A3AFF), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                Button(
                    // 건너뛰기 → 오답노트로 보내고 세트에서 제거(스킵만으로도 완료 가능)
                    onClick = {
                        onWordSkipped(current)
                        session.skipOut()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8A8A8A)),
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(vertical = 16.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("건너뛰기", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                Button(
                    // 정확히 인식(solved)됐을 때만 제출 가능 — 인식 전에는 넘어갈 수 없다.
                    onClick = {
                        if (solved) {
                            onWordCompleted(current, targetConfidence)
                            // 단어를 하나 익힐 때마다 완료 푸시 알림(설정에서 알림이 켜진 경우에만)
                            Notifier.notifyWordLearned(context, current.label)
                            session.submit()
                        }
                    },
                    enabled = solved,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF4A3AFF),
                        disabledContainerColor = Color(0xFFC3C7E8)
                    ),
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(vertical = 16.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        if (solved) "정답 제출" else "인식 대기중",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
            }
        }
    }
}

// ===== 3) 결과 화면 =====
@Composable
private fun LearningResultView(
    session: LearningSession,
    onDone: () -> Unit,
    onRestart: () -> Unit
) {
    val setSize = session.total
    val completed = session.completed
    val skips = session.skips

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = Color(0xFF4A3AFF),
                    shape = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)
                )
                .statusBarsPadding()
                .padding(top = 32.dp, bottom = 40.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(88.dp)
                        .background(Color.White, shape = CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = null,
                        tint = Color(0xFF4A3AFF),
                        modifier = Modifier.size(52.dp)
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                Text("학습 완료!", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text("오늘의 단어 ${setSize}개를 모두 학습했어요", color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // 결과 요약 통계
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StatPill(value = "$completed", label = "완료 단어", modifier = Modifier.weight(1f))
                StatPill(value = "$skips", label = "건너뛴 횟수", modifier = Modifier.weight(1f))
                StatPill(value = "+${completed * 15}", label = "획득 XP", modifier = Modifier.weight(1f))
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFFE0F2E9))
                    .padding(16.dp)
            ) {
                Text(
                    "잘하셨어요! 꾸준함이 실력을 만듭니다. 내일도 이어가 볼까요?",
                    color = Color(0xFF2E7D5B), fontSize = 14.sp, fontWeight = FontWeight.Medium
                )
            }

            Button(
                onClick = onRestart,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4A3AFF)),
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(vertical = 16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("다시 학습하기", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
            OutlinedButton(
                onClick = onDone,
                shape = RoundedCornerShape(16.dp),
                border = androidx.compose.foundation.BorderStroke(1.5.dp, Color(0xFF4A3AFF)),
                contentPadding = PaddingValues(vertical = 16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("완료", color = Color(0xFF4A3AFF), fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
        }
    }
}

// ===== 난이도별 학습 =====
// 세트 선택 → 학습(오늘의 단어 진행 화면 재사용) → 결과 순으로 전환한다.
@Composable
fun LevelLearningScreen(session: LearningSession, onExit: () -> Unit) {
    val app = LocalAppState.current
    LaunchedEffect(session.finished) {
        if (session.finished) app.onLessonFinished("난이도별 학습")
    }
    when {
        session.finished -> LearningResultView(
            session = session,
            onDone = { session.reset(); onExit() },
            onRestart = { session.reset() }
        )
        session.inProgress -> LearningActiveView(
            session = session,
            onPause = onExit,
            title = "난이도별 학습",
            onWordCompleted = { _, conf -> app.recordWordLearned(conf) },
            onWordSkipped = { app.addWrong(it.label) }
        )
        else -> WordSetChooserView(session = session, onExit = onExit)
    }
}

// 난이도별 학습: 단어 세트 선택 화면
// 세트를 고르면 그 세트 안에서(또는 "전체 단어"에서) 학습할 단어를 직접 골라 시작한다.
@Composable
private fun WordSetChooserView(session: LearningSession, onExit: () -> Unit) {
    // 단어 고르기 화면으로 넘어갈 세트(null 이면 세트 목록을 보여준다).
    var pickerSet by remember { mutableStateOf<WordSet?>(null) }
    pickerSet?.let { set ->
        WordPickerView(
            set = set,
            session = session,
            onBack = { pickerSet = null }
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = Color(0xFF4A3AFF),
                    shape = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)
                )
                .statusBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp)
        ) {
            Column {
                TextButton(onClick = onExit) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = Color.White)
                        Text("학습", color = Color.White, fontSize = 16.sp)
                    }
                }
                Column(modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text("난이도별 학습", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Text("단어장을 고른 뒤 원하는 단어만 선택하세요", color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp)
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            CHOOSER_SETS.forEach { set ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { pickerSet = set },
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    shape = RoundedCornerShape(20.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .background(Color(0xFFEAE7FB), shape = RoundedCornerShape(16.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("${set.words.size}", color = Color(0xFF4A3AFF), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            }
                            Spacer(modifier = Modifier.width(16.dp))
                            Column {
                                Text(set.name, color = Color.Black, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                Text(set.description, color = Color.Gray, fontSize = 13.sp)
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Icon(
                            Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = Color(0xFF4A3AFF),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
    }
}

// 난이도별 학습: 세트(또는 전체 단어) 안에서 학습할 단어를 직접 고르는 화면.
// 기본은 전체 선택. 최소 1개 이상 골라야 시작할 수 있다.
@Composable
private fun WordPickerView(set: WordSet, session: LearningSession, onBack: () -> Unit) {
    // 선택된 단어의 label 집합(처음엔 전부 선택).
    val selected = remember(set.name) {
        mutableStateListOf<String>().apply { addAll(set.words.map { it.label }) }
    }
    val allSelected = selected.size == set.words.size

    Column(modifier = Modifier.fillMaxSize()) {
        // 헤더
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = Color(0xFF4A3AFF),
                    shape = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)
                )
                .statusBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp)
        ) {
            Column {
                TextButton(onClick = onBack) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = Color.White)
                        Text("단어장", color = Color.White, fontSize = 16.sp)
                    }
                }
                Column(modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text(set.name, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    Text("학습할 단어를 선택하세요", color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp)
                }
            }
        }

        // 전체 선택/해제 + 선택 개수
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "${selected.size} / ${set.words.size} 선택됨",
                color = Color(0xFF4A3AFF),
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            TextButton(onClick = {
                if (allSelected) selected.clear()
                else { selected.clear(); selected.addAll(set.words.map { it.label }) }
            }) {
                Text(
                    if (allSelected) "전체 해제" else "전체 선택",
                    color = Color(0xFF4A3AFF),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // 단어 목록(체크 토글)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            set.words.forEach { word ->
                val isOn = selected.contains(word.label)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (isOn) Color(0xFFEAE7FB) else Color(0xFFF0EEE8))
                        .clickable {
                            if (isOn) selected.remove(word.label) else selected.add(word.label)
                        }
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            word.prompt,
                            color = Color.Black,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(word.category, color = Color.Gray, fontSize = 12.sp)
                    }
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(if (isOn) Color(0xFF4A3AFF) else Color(0xFFD5D2CC)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isOn) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        // 시작 버튼
        Button(
            onClick = {
                val chosen = set.words.filter { selected.contains(it.label) }
                if (chosen.isNotEmpty()) session.startWithWords(chosen)
            },
            enabled = selected.isNotEmpty(),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF4A3AFF),
                disabledContainerColor = Color(0xFFC3C7E8)
            ),
            shape = RoundedCornerShape(16.dp),
            contentPadding = PaddingValues(vertical = 16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 16.dp)
        ) {
            Text(
                if (selected.isEmpty()) "단어를 선택하세요" else "학습 시작 (${selected.size}개)",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            )
        }
    }
}

// ===== 문장 연습 =====
// 세션 상태에 따라 연습 화면 / 결과 화면을 전환한다.
@Composable
fun SentencePracticeScreen(session: SentenceSession, onExit: () -> Unit) {
    val app = LocalAppState.current
    LaunchedEffect(session.finished) {
        if (session.finished) app.onLessonFinished("문장 연습")
    }
    when {
        session.finished -> SentenceResultView(
            session = session,
            onDone = { session.reset(); onExit() },
            onRestart = { session.start() }
        )
        session.inProgress -> SentenceActiveView(session = session, onPause = onExit)
        else -> {
            // 진입 즉시 첫 문장부터 시작
            LaunchedEffect(Unit) { session.start() }
        }
    }
}

// 문장 연습 진행 화면
@Composable
private fun SentenceActiveView(session: SentenceSession, onPause: () -> Unit) {
    val context = LocalContext.current
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasCameraPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    val sentence = session.current ?: return
    val token = session.currentToken ?: return
    val targetWord = token.label
    val tokenKey = "${session.index}:${session.tokenIndex}"

    // ===== 실시간 인식 상태 (어절이 바뀌면 자동 리셋: remember 키 = 현재 어절) =====
    var recognized by remember(tokenKey) { mutableStateOf<String?>(null) }
    var recognizedProb by remember(tokenKey) { mutableStateOf(0f) }
    var targetConfidence by remember(tokenKey) { mutableStateOf(0f) }
    var solved by remember(tokenKey) { mutableStateOf(false) }

    // 인식 성공하면 초록 피드백을 잠깐 보여준 뒤 자동으로 다음 어절/문장으로 넘어간다.
    LaunchedEffect(tokenKey, solved) {
        if (solved) {
            kotlinx.coroutines.delay(700)
            session.advanceToken()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        // ===== 상단 헤더 (문장 진행도) =====
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = Color(0xFF4A3AFF),
                    shape = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)
                )
                .statusBarsPadding()
                .padding(start = 16.dp, end = 20.dp, top = 8.dp, bottom = 24.dp)
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onPause) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = Color.White)
                            Text("문장 연습", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Text(
                        "${session.index + 1}/${session.total}",
                        color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { ((session.index).toFloat() / session.total).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .height(10.dp),
                    color = Color(0xFF8CE765),
                    trackColor = Color.White.copy(alpha = 0.3f),
                    strokeCap = StrokeCap.Round
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text("문장 진행도", color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 8.dp))
            }
        }

        // ===== 본문 =====
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("이 문장을 수어로 표현해보세요", color = Color.Gray, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(modifier = Modifier.height(16.dp))

            // 문장 표시: 이전 어절(회색) · 현재 어절(진한 검정, 크게) · 다음 어절(회색).
            // 그 밖의 어절은 표시하지 않는다.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val prev = sentence.tokens.getOrNull(session.tokenIndex - 1)
                val next = sentence.tokens.getOrNull(session.tokenIndex + 1)
                if (prev != null) {
                    Text(prev.display, color = Color(0xFFBDBDBD), fontSize = 20.sp, fontWeight = FontWeight.Medium)
                    Spacer(modifier = Modifier.width(10.dp))
                }
                Text(
                    token.display,
                    color = if (solved) Color(0xFF2E7D5B) else Color.Black,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold
                )
                if (next != null) {
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(next.display, color = Color(0xFFBDBDBD), fontSize = 20.sp, fontWeight = FontWeight.Medium)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text("어절 ${session.tokenIndex + 1}/${sentence.tokens.size}", color = Color.Gray, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(20.dp))

            // 카메라 + 손 랜드마크
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.15f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xFFDCD7CD)),
                contentAlignment = Alignment.Center
            ) {
                if (hasCameraPermission) {
                    SignRecognitionView(
                        modifier = Modifier.fillMaxSize(),
                        targetWord = targetWord,
                        onPrediction = { label, prob ->
                            recognized = label
                            recognizedProb = prob
                            if (label == targetWord && prob > targetConfidence) {
                                targetConfidence = prob
                            }
                            if (label == targetWord && prob >= 0.6f) {
                                solved = true
                            }
                        }
                    )
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("카메라 권한이 필요합니다", color = Color.DarkGray, fontSize = 14.sp)
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4A3AFF)),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("카메라 권한 허용", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(20.dp))

            // 피드백 배너 (정답 인식 시 초록 테두리)
            val success = solved || (recognized == targetWord && recognizedProb >= 0.6f)
            val bannerBg = if (success) Color(0xFFE0F2E9) else Color(0xFFF5EAD6)
            val bannerBar = if (success) Color(0xFF43A047) else Color(0xFFED9B4D)
            val bannerTitleColor = if (success) Color(0xFF2E7D5B) else Color(0xFF8A5A1B)
            val bannerBodyColor = if (success) Color(0xFF43A047) else Color(0xFFB07A2E)
            val bannerTitle = when {
                success -> "좋아요!"
                recognized != null -> "인식 중…"
                else -> "손을 화면에 보여주세요"
            }
            val bannerBody = when {
                success -> "'${token.label}' 동작을 인식했어요. 다음으로 넘어갑니다."
                recognized != null -> "현재 인식: $recognized (${(recognizedProb * 100f).toInt()}%)"
                else -> "'${token.display}'(어원 '${token.label}') 동작을 시작하세요."
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(bannerBg)
                    .border(
                        width = 2.dp,
                        color = if (success) Color(0xFF43A047) else Color.Transparent,
                        shape = RoundedCornerShape(16.dp)
                    )
                    .padding(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .width(5.dp)
                            .height(44.dp)
                            .background(bannerBar, shape = RoundedCornerShape(3.dp))
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Column {
                        Text(bannerTitle, color = bannerTitleColor, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text(bannerBody, color = bannerBodyColor, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            Spacer(modifier = Modifier.height(20.dp))

            // 정확도 진행 바
            val accuracyPct = (targetConfidence * 100f).toInt()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("정확도", color = Color.Black, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text("$accuracyPct%", color = Color.Black, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { targetConfidence.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp),
                color = Color(0xFF43A047),
                trackColor = Color.LightGray.copy(alpha = 0.4f),
                strokeCap = StrokeCap.Round
            )
            Spacer(modifier = Modifier.height(24.dp))

            // 일시정지 / 문장 건너뛰기
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onPause,
                    shape = RoundedCornerShape(16.dp),
                    border = androidx.compose.foundation.BorderStroke(1.5.dp, Color(0xFF4A3AFF)),
                    contentPadding = PaddingValues(vertical = 16.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("일시정지", color = Color(0xFF4A3AFF), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                Button(
                    onClick = { session.skipSentence() },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8A8A8A)),
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(vertical = 16.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("문장 건너뛰기", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }
        }
    }
}

// 문장 연습 결과 화면
@Composable
private fun SentenceResultView(
    session: SentenceSession,
    onDone: () -> Unit,
    onRestart: () -> Unit
) {
    val total = session.total
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = Color(0xFF4A3AFF),
                    shape = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)
                )
                .statusBarsPadding()
                .padding(top = 32.dp, bottom = 40.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(88.dp)
                        .background(Color.White, shape = CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = null,
                        tint = Color(0xFF4A3AFF),
                        modifier = Modifier.size(52.dp)
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                Text("문장 연습 완료!", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text("문장 ${total}개를 모두 연습했어요", color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StatPill(value = "$total", label = "연습 문장", modifier = Modifier.weight(1f))
                StatPill(value = "+${total * 20}", label = "획득 XP", modifier = Modifier.weight(1f))
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFFE0F2E9))
                    .padding(16.dp)
            ) {
                Text(
                    "문장을 이어 표현하는 감각이 늘고 있어요. 반복할수록 자연스러워집니다!",
                    color = Color(0xFF2E7D5B), fontSize = 14.sp, fontWeight = FontWeight.Medium
                )
            }

            Button(
                onClick = onRestart,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4A3AFF)),
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(vertical = 16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("다시 연습하기", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
            OutlinedButton(
                onClick = onDone,
                shape = RoundedCornerShape(16.dp),
                border = androidx.compose.foundation.BorderStroke(1.5.dp, Color(0xFF4A3AFF)),
                contentPadding = PaddingValues(vertical = 16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("완료", color = Color(0xFF4A3AFF), fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
        }
    }
}

// 정확도/XP/반응속도용 라벤더 알약 통계 칸
@Composable
fun StatPill(value: String, label: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(Color(0xFFEAE7FB))
            .padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(value, color = Color(0xFF4A3AFF), fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(label, color = Color.Gray, fontSize = 12.sp)
    }
}

@Composable
fun GameScreen(
    onBackClick: () -> Unit,
    onStartWordFishing: () -> Unit = {}
) {
    // 선택된 게임 카테고리 (학습 화면과 동일하게 파란 강조 + 시작하기 버튼)
    var selectedCategory by remember { mutableStateOf("단어 낚시") }

    // 진입 즉시 "단어 낚시" 카드로 포커스(파란 박스 강조) 이동
    val wordFishingFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        selectedCategory = "단어 낚시"
        wordFishingFocusRequester.requestFocus()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        // 1. 게임 헤더 영역
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = Color(0xFF4A3AFF),
                    shape = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)
                )
                .statusBarsPadding()
                .padding(top = 24.dp, start = 16.dp, end = 16.dp, bottom = 32.dp)
        ) {
            Column {
                TextButton(onClick = onBackClick) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = Color.White)
                        Text("홈", color = Color.White, fontSize = 16.sp)
                    }
                }
                Column(modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text("게임", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Text("수어 학습을 재미있게 즐겨보세요", color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp)
                }
            }
        }

        // 2. 게임 카드 목록 영역
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            GameCategoryCard(
                title = "단어 낚시",
                subtitle = "떨어지는 단어를 수어로 받아치는\n반사신경 디펜스 게임",
                iconColor = Color(0xFF4A3AFF),
                isSelected = selectedCategory == "단어 낚시",
                onClick = { selectedCategory = "단어 낚시" },
                focusRequester = wordFishingFocusRequester,
                onStart = onStartWordFishing,
                startLabel = "시작하기"
            )

            GameCategoryCard(
                title = "시뮬레이션",
                subtitle = "'학교생활' 속에서 수어로 대화하는\n1인칭 스토리 RPG",
                iconColor = Color(0xFFED744D),
                tags = listOf("등교", "급식", "하교"),
                isSelected = selectedCategory == "시뮬레이션",
                onClick = { selectedCategory = "시뮬레이션" },
                onStart = {},
                startLabel = "준비 중"
            )

            GameCategoryCard(
                title = "롤플레잉",
                subtitle = "실무 현장에서의 수어 사용을\n직접 연습해요",
                iconColor = Color(0xFF43A047),
                isSelected = selectedCategory == "롤플레잉",
                onClick = { selectedCategory = "롤플레잉" },
                onStart = {},
                startLabel = "준비 중"
            )
        }
    }
}

@Composable
fun GameCategoryCard(
    title: String,
    subtitle: String,
    iconColor: Color,
    tags: List<String>? = null,
    isSelected: Boolean = false,
    onClick: () -> Unit = {},
    focusRequester: FocusRequester? = null,
    onStart: () -> Unit = {},
    startLabel: String = "시작하기"
) {
    // 선택 시 살짝 커지는 애니메이션 (학습 카드와 동일)
    val scale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (isSelected) 1.03f else 1.0f,
        label = "GameCardScale"
    )

    val focusModifier = if (focusRequester != null) {
        Modifier
            .focusRequester(focusRequester)
            .focusable()
    } else Modifier

    Card(
        modifier = Modifier
            .fillMaxWidth()
            // 고정 높이 대신 '최소 높이' → 큰 글씨/태블릿에서도 시작 버튼이 잘리지 않는다.
            .heightIn(min = ((if (isSelected) 210 else 160) * LocalDensity.current.fontScale).dp)
            .graphicsLayer(scaleX = scale, scaleY = scale)
            .then(
                if (isSelected) Modifier.border(
                    width = 3.dp,
                    color = Color(0xFF8CE765),
                    shape = RoundedCornerShape(32.dp)
                ) else Modifier
            )
            .then(focusModifier),
        onClick = onClick,
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) Color(0xFF4A3AFF) else Color.White
        ),
        shape = RoundedCornerShape(32.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isSelected) 8.dp else 2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 왼쪽 아이콘 박스
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .background(
                            if (isSelected) Color.White.copy(alpha = 0.25f) else iconColor,
                            shape = RoundedCornerShape(20.dp)
                        )
                )

                Spacer(modifier = Modifier.width(20.dp))

                // 오른쪽 텍스트 영역
                Column(verticalArrangement = Arrangement.Center) {
                    Text(
                        text = title,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isSelected) Color.White else Color.Black
                    )
                    Text(
                        text = subtitle,
                        fontSize = 13.sp,
                        color = if (isSelected) Color.White.copy(alpha = 0.85f) else Color.Gray,
                        lineHeight = 18.sp
                    )

                    // 태그가 있는 경우 표시
                    if (tags != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            tags.forEach { tag ->
                                Surface(
                                    color = if (isSelected) Color.White.copy(alpha = 0.2f) else Color(0xFFF5F2EB),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = tag,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        fontSize = 11.sp,
                                        color = if (isSelected) Color.White else Color.Gray
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 선택되어 있을 때만 시작하기 버튼 표시 (학습 카드와 동일)
            if (isSelected) {
                Spacer(modifier = Modifier.weight(1f))
                Button(
                    onClick = onStart,
                    enabled = startLabel != "준비 중",
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        disabledContainerColor = Color.White.copy(alpha = 0.4f)
                    ),
                    shape = RoundedCornerShape(14.dp),
                    // 최소 크기를 고정해 좁은/넓은 화면 어디서도 버튼이 작아지지 않게 한다.
                    modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 28.dp, vertical = 12.dp)
                ) {
                    Text(
                        startLabel,
                        color = if (startLabel != "준비 중") Color(0xFF4A3AFF) else Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
fun GameScreenPreview() {
    SLingoTheme {
        GameScreen(onBackClick = {})
    }
}

// ===== 단어 낚시 게임 =====
// 타자 연습 프로그램 '산성비'를 모티브로 한 디펜스 미니게임.
// 화면 위에서 아래로 떨어지는 단어가 바닥에 닿기 전에 카메라 앞에서 수어 동작을 취해 없앤다.
// 목표 단어 수를 모두 없애면 승리, 놓친 단어가 쌓여 HP가 0이 되면 게임 오버.

// 떨어지는 단어 하나. y 는 0(맨 위)~1(바닥) 진행도.
class FallingWord(
    val id: Long,
    val word: WordItem,
    val x: Float,          // 가로 위치 0~1
    initialY: Float,
    val fallSpeed: Float,  // 초당 y 증가량
) {
    var y by mutableFloatStateOf(initialY)
}

class WordFishingGame {
    // ===== 설정 =====
    val totalTarget = 20      // 없애야 하는 총 단어 수(승리 조건)
    private val maxConcurrent = 4  // 화면에 동시에 떠 있는 최대 단어 수
    val maxHp = 5

    // ===== 관찰 가능한 상태 =====
    var score by mutableIntStateOf(0); private set
    var combo by mutableIntStateOf(0); private set
    var bestCombo by mutableIntStateOf(0); private set
    var cleared by mutableIntStateOf(0); private set
    var missed by mutableIntStateOf(0); private set
    var hp by mutableIntStateOf(maxHp); private set
    var paused by mutableStateOf(false); private set
    var finished by mutableStateOf(false); private set
    var won by mutableStateOf(false); private set
    var recognizedLabel by mutableStateOf<String?>(null); private set
    var recognizedProb by mutableFloatStateOf(0f); private set
    var feedbackTitle by mutableStateOf("준비하세요!"); private set
    var feedbackBody by mutableStateOf("떨어지는 단어를 수어로 없애세요"); private set

    val falling = mutableStateListOf<FallingWord>()

    val remaining: Int get() = (totalTarget - cleared).coerceAtLeast(0)
    val accuracy: Int get() {
        val attempts = cleared + missed
        return if (attempts == 0) 100 else (cleared * 100 / attempts)
    }

    // ===== 내부 상태 =====
    private var spawned = 0
    private var spawnTimer = 0f
    private var spawnInterval = 2.0f
    private var nextId = 0L
    private var hitCooldown = 0f
    private var feedbackTimer = 0f
    // 인식 콜백은 백그라운드 스레드에서 오므로 최신 값만 보관하고 처리는 프레임 루프에서.
    @Volatile private var pendingLabel: String? = null
    @Volatile private var pendingProb = 0f

    fun reset() {
        score = 0; combo = 0; bestCombo = 0; cleared = 0; missed = 0
        hp = maxHp; paused = false; finished = false; won = false
        recognizedLabel = null; recognizedProb = 0f
        feedbackTitle = "준비하세요!"; feedbackBody = "떨어지는 단어를 수어로 없애세요"
        falling.clear()
        spawned = 0; spawnTimer = 0f; spawnInterval = 2.0f; nextId = 0L
        hitCooldown = 0f; feedbackTimer = 0f
        pendingLabel = null; pendingProb = 0f
    }

    fun togglePause() { if (!finished) paused = !paused }

    // 실시간 인식 결과(백그라운드 스레드).
    fun reportPrediction(label: String, prob: Float) {
        pendingLabel = label
        pendingProb = prob
    }

    // 프레임 루프에서 호출. dt = 지난 프레임과의 시간차(초).
    fun update(dt: Float) {
        if (paused || finished) return

        // 하이라이트용 최신 예측 반영
        recognizedLabel = pendingLabel
        recognizedProb = pendingProb

        if (hitCooldown > 0f) hitCooldown -= dt
        if (feedbackTimer > 0f) {
            feedbackTimer -= dt
            if (feedbackTimer <= 0f && combo > 0) {
                feedbackTitle = "좋아요!"
                feedbackBody = "${combo}콤보 유지중!"
            }
        }

        // 스폰
        spawnTimer += dt
        if (spawnTimer >= spawnInterval && falling.size < maxConcurrent && spawned < totalTarget) {
            spawnTimer = 0f
            spawnWord()
        }

        // 낙하 & 바닥 도달 처리
        val toRemove = ArrayList<FallingWord>()
        for (fw in falling) {
            fw.y += fw.fallSpeed * dt
            if (fw.y >= 1f) toRemove.add(fw)
        }
        if (toRemove.isNotEmpty()) {
            falling.removeAll(toRemove)
            repeat(toRemove.size) { onMiss() }
        }

        // 인식으로 단어 제거 시도
        tryHit()

        // 종료 판정
        if (hp <= 0) endGame(false)
        else if (cleared >= totalTarget) endGame(true)
    }

    private fun spawnWord() {
        val word = ALL_WORDS_SET.words[kotlin.random.Random.nextInt(ALL_WORDS_SET.words.size)]
        val x = kotlin.random.Random.nextFloat() * 0.72f + 0.02f
        // 진행할수록 조금씩 빨라진다.
        val speed = 0.05f + kotlin.random.Random.nextFloat() * 0.03f + cleared * 0.0015f
        falling.add(FallingWord(nextId++, word, x, 0f, speed))
        spawned++
        spawnInterval = (2.0f - cleared * 0.045f).coerceAtLeast(1.1f)
    }

    private fun tryHit() {
        if (hitCooldown > 0f) return
        val label = pendingLabel ?: return
        if (pendingProb < HIT_THRESHOLD) return
        // 같은 라벨 중 가장 바닥에 가까운(가장 급한) 단어부터 제거.
        val target = falling.filter { it.word.label == label }.maxByOrNull { it.y } ?: return
        falling.remove(target)
        cleared++
        combo++
        if (combo > bestCombo) bestCombo = combo
        // 낮게 잡을수록 + 콤보 배수만큼 고득점.
        val urgency = 1f + target.y
        val comboMul = 1f + combo * 0.1f
        score += (50 * urgency * comboMul).toInt()
        hitCooldown = 0.7f
        pendingLabel = null
        val title = if (combo >= 3) "완벽해요!" else "좋아요!"
        val body = if (combo >= 2) "'${target.word.prompt}' 제거 · ${combo}콤보!" else "'${target.word.prompt}' 제거!"
        setFeedback(title, body)
    }

    private fun onMiss() {
        missed++
        combo = 0
        hp = (hp - 1).coerceAtLeast(0)
        setFeedback("놓쳤어요!", "단어가 바닥에 닿았어요. 집중하세요!")
    }

    private fun setFeedback(title: String, body: String, holdSec: Float = 1.5f) {
        feedbackTitle = title
        feedbackBody = body
        feedbackTimer = holdSec
    }

    private fun endGame(win: Boolean) {
        finished = true
        won = win
        falling.clear()
    }

    companion object {
        const val HIT_THRESHOLD = 0.6f
    }
}

@Composable
fun WordFishingScreen(game: WordFishingGame, onExit: () -> Unit) {
    val context = LocalContext.current
    val app = LocalAppState.current
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasCameraPermission = granted }

    LaunchedEffect(Unit) {
        // 재진입 시 이전 게임이 끝나 있으면 새 게임으로.
        if (game.finished) game.reset()
        if (!hasCameraPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
        // 실제 '진행 → 종료' 전이 때만 1회 기록(재진입 시 중복 방지)
        var wasFinished = game.finished
        snapshotFlow { game.finished }.collect { fin ->
            if (fin && !wasFinished) app.recordGameResult("단어 낚시", score = game.score, xpGain = 30)
            wasFinished = fin
        }
    }

    // ===== 게임 프레임 루프 =====
    LaunchedEffect(game.paused, game.finished) {
        if (!game.paused && !game.finished) {
            var last = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                game.update(((now - last) / 1_000_000_000.0).toFloat())
                last = now
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            // ===== 상단 헤더 =====
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        color = Color(0xFF4A3AFF),
                        shape = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)
                    )
                    .statusBarsPadding()
                    .padding(start = 8.dp, end = 20.dp, top = 8.dp, bottom = 20.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = onExit) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = Color.White)
                                Text("게임", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Surface(
                            color = Color.White.copy(alpha = 0.2f),
                            shape = RoundedCornerShape(20.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.3f))
                        ) {
                            Text(
                                "${game.score}점",
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    // HP 바 (놓치면 줄어든다)
                    val hpFrac = game.hp.toFloat() / game.maxHp
                    val hpColor = when {
                        game.hp >= 3 -> Color(0xFF8CE765)
                        game.hp == 2 -> Color(0xFFED9B4D)
                        else -> Color(0xFFE05B5B)
                    }
                    LinearProgressIndicator(
                        progress = { hpFrac },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                            .height(10.dp),
                        color = hpColor,
                        trackColor = Color.White.copy(alpha = 0.3f),
                        strokeCap = StrokeCap.Round
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 16.dp)
            ) {
                // ===== 플레이 필드 (떨어지는 단어) =====
                // 배경 별빛(고정 위치). remember 로 recomposition 마다 위치가 흔들리지 않게.
                val starField = remember {
                    val r = kotlin.random.Random(42)
                    List(28) { Triple(r.nextFloat(), r.nextFloat(), r.nextFloat()) }
                }
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color(0xFF2A2358),
                                    Color(0xFF1B1638),
                                    Color(0xFF0D0B18)
                                )
                            )
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(24.dp))
                ) {
                    val fieldW = maxWidth
                    val fieldH = maxHeight

                    // 배경 별빛
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        starField.forEach { (sx, sy, seed) ->
                            drawCircle(
                                color = Color.White.copy(alpha = 0.08f + seed * 0.22f),
                                radius = 1.dp.toPx() + seed * 1.6.dp.toPx(),
                                center = Offset(sx * size.width, sy * size.height)
                            )
                        }
                    }

                    // 상단 은은한 글로우
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(110.dp)
                            .align(Alignment.TopCenter)
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        Color(0xFF6C63FF).copy(alpha = 0.28f),
                                        Color.Transparent
                                    )
                                )
                            )
                    )

                    // 바닥 위험존 (붉게 번지는 밴드)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .align(Alignment.BottomCenter)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, Color(0xFFE05B5B).copy(alpha = 0.30f))
                                )
                            )
                    )
                    // 바닥 위험선 (은은한 글로우)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .align(Alignment.BottomCenter)
                            .offset(y = (-6).dp)
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        Color(0xFFE05B5B).copy(alpha = 0.15f),
                                        Color(0xFFFF6B6B).copy(alpha = 0.85f),
                                        Color(0xFFE05B5B).copy(alpha = 0.15f)
                                    )
                                )
                            )
                    )

                    game.falling.forEach { fw ->
                        val isRecognized = game.recognizedLabel == fw.word.label &&
                            game.recognizedProb >= 0.4f
                        // (배경 그라데이션, 테두리) 조합
                        val chipBrush: Brush
                        val borderColor: Color
                        when {
                            isRecognized -> {
                                chipBrush = Brush.verticalGradient(listOf(Color(0xFF5FC27E), Color(0xFF3E9E63)))
                                borderColor = Color(0xFFB6F5C9)
                            }
                            fw.y > 0.7f -> {
                                chipBrush = Brush.verticalGradient(listOf(Color(0xFFB84B4B), Color(0xFF7E2E2E)))
                                borderColor = Color(0xFFFF9E9E)
                            }
                            else -> {
                                chipBrush = Brush.verticalGradient(listOf(Color(0xFF474169), Color(0xFF322D4E)))
                                borderColor = Color.White.copy(alpha = 0.18f)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .offset(
                                    x = fieldW * fw.x,
                                    y = (fieldH - 44.dp) * fw.y.coerceIn(0f, 1f)
                                )
                                .clip(RoundedCornerShape(14.dp))
                                .background(chipBrush)
                                .border(1.dp, borderColor, RoundedCornerShape(14.dp))
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                fw.word.prompt,
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    if (game.falling.isEmpty() && !game.finished) {
                        Text(
                            "곧 단어가 떨어집니다…",
                            color = Color.White.copy(alpha = 0.45f),
                            fontSize = 14.sp,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // ===== 카메라 + 손 랜드마크 =====
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1.6f)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xFFDCD7CD)),
                    contentAlignment = Alignment.Center
                ) {
                    if (hasCameraPermission) {
                        SignRecognitionView(
                            modifier = Modifier.fillMaxSize(),
                            targetWord = null,
                            onPrediction = { label, prob -> game.reportPrediction(label, prob) }
                        )
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("카메라 권한이 필요합니다", color = Color.DarkGray, fontSize = 14.sp)
                            Spacer(modifier = Modifier.height(8.dp))
                            Button(
                                onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4A3AFF)),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("카메라 권한 허용", color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // ===== 통계 3칸 =====
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    StatPill(value = "${game.accuracy}%", label = "정확도", modifier = Modifier.weight(1f))
                    StatPill(value = "x${game.combo}", label = "콤보", modifier = Modifier.weight(1f))
                    StatPill(value = "${game.remaining}", label = "남은 단어", modifier = Modifier.weight(1f))
                }

                Spacer(modifier = Modifier.height(16.dp))

                // ===== 피드백 배너 =====
                val success = game.feedbackTitle == "완벽해요!" || game.feedbackTitle == "좋아요!"
                val miss = game.feedbackTitle == "놓쳤어요!"
                val bannerBg = when {
                    miss -> Color(0xFFF7E0E0)
                    success -> Color(0xFFECEAFE)
                    else -> Color(0xFFF5EAD6)
                }
                val bannerBar = when {
                    miss -> Color(0xFFE05B5B)
                    success -> Color(0xFF4A3AFF)
                    else -> Color(0xFFED9B4D)
                }
                val bannerTitleColor = when {
                    miss -> Color(0xFFB03A3A)
                    success -> Color(0xFF4A3AFF)
                    else -> Color(0xFF8A5A1B)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(bannerBg)
                        .padding(16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .width(5.dp)
                                .height(44.dp)
                                .background(bannerBar, shape = RoundedCornerShape(3.dp))
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Column {
                            Text(game.feedbackTitle, color = bannerTitleColor, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            Text(game.feedbackBody, color = bannerTitleColor.copy(alpha = 0.85f), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // ===== 일시정지 / 다시하기 =====
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = { game.togglePause() },
                        shape = RoundedCornerShape(16.dp),
                        border = androidx.compose.foundation.BorderStroke(1.5.dp, Color(0xFF8A8A8A)),
                        contentPadding = PaddingValues(vertical = 16.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            if (game.paused) "이어하기" else "일시 정지",
                            color = Color(0xFF555555),
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                    }
                    Button(
                        onClick = { game.reset() },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4A3AFF)),
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(vertical = 16.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("다시하기", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
            }
        }

        // ===== 일시정지 오버레이 =====
        if (game.paused && !game.finished) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("일시 정지", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = { game.togglePause() },
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White),
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(horizontal = 40.dp, vertical = 14.dp)
                    ) {
                        Text("이어하기", color = Color(0xFF4A3AFF), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                }
            }
        }

        // ===== 결과 오버레이 =====
        if (game.finished) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center
            ) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    shape = RoundedCornerShape(28.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(80.dp)
                                .background(
                                    if (game.won) Color(0xFF4A3AFF) else Color(0xFFE05B5B),
                                    shape = CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(46.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            if (game.won) "클리어!" else "게임 오버",
                            color = Color.Black,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (game.won) "모든 단어를 없앴어요!" else "단어가 너무 많이 쌓였어요",
                            color = Color.Gray,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(20.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            StatPill(value = "${game.score}", label = "점수", modifier = Modifier.weight(1f))
                            StatPill(value = "x${game.bestCombo}", label = "최고 콤보", modifier = Modifier.weight(1f))
                            StatPill(value = "${game.accuracy}%", label = "정확도", modifier = Modifier.weight(1f))
                        }
                        Spacer(modifier = Modifier.height(20.dp))
                        Button(
                            onClick = { game.reset() },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4A3AFF)),
                            shape = RoundedCornerShape(16.dp),
                            contentPadding = PaddingValues(vertical = 16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("다시하기", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                        OutlinedButton(
                            onClick = onExit,
                            shape = RoundedCornerShape(16.dp),
                            border = androidx.compose.foundation.BorderStroke(1.5.dp, Color(0xFF4A3AFF)),
                            contentPadding = PaddingValues(vertical = 16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("게임 목록으로", color = Color(0xFF4A3AFF), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                    }
                }
            }
        }
    }
}

// ===== 시뮬레이션: '학교생활' 스토리텔링 1인칭 수어 RPG =====
// 하나의 학교 하루를 배경으로, 각 스테이지에서 상황과 문맥에 맞는 단어를 수어로
// 정확히 표현해야만 NPC가 반응하거나 잠긴 문이 열리며 다음 스테이지로 넘어간다.

data class QuestScene(
    val location: String,        // 장소 이름 (예: "교문 앞")
    val locationEmoji: String,   // 장소 이모지
    val npcName: String?,        // NPC 이름 (null 이면 문/상황 퍼즐)
    val npcEmoji: String,        // NPC/오브젝트 이모지
    val situation: String,       // 상황 설명(나레이션)
    val line: String,            // NPC 대사 또는 안내문
    val task: String,            // 미션 안내
    val requiredLabel: String,   // 인식해야 하는 라벨 (WORD_BANK 기준)
    val requiredPrompt: String,  // 화면에 보여줄 제시 단어
    val success: String,         // 성공 시 반응 문구
    val accent: Color,           // 장소 테마 색
    val isDoor: Boolean = false, // 잠긴 문 퍼즐 여부
)

// 등교 → 수업 → 급식 → 하교 → 귀가로 이어지는 하루 스토리(8스테이지).
val SCHOOL_STORY = listOf(
    QuestScene(
        location = "교문 앞", locationEmoji = "🏫",
        npcName = "민준", npcEmoji = "🧑‍🎓",
        situation = "상쾌한 아침, 친구 민준이가 손을 흔들며 다가와요.",
        line = "안녕! 오늘도 같이 학교 가자.",
        task = "친구 민준에게 '안녕하세요'라고 수어로 인사하세요.",
        requiredLabel = "안녕", requiredPrompt = "안녕하세요",
        success = "민준이가 활짝 웃으며 함께 교문을 지나요.",
        accent = Color(0xFF5B9BE0),
    ),
    QuestScene(
        location = "교실 문", locationEmoji = "🚪",
        npcName = null, npcEmoji = "🔒",
        situation = "교실 문이 잠겨 있어요. 옆에 작은 안내판이 붙어 있네요.",
        line = "안내판: '학교' 수어를 표현하면 문이 열립니다.",
        task = "'학교'를 수어로 표현해 잠긴 문을 여세요.",
        requiredLabel = "학교", requiredPrompt = "학교",
        success = "잠긴 문이 스르륵 열리며 교실이 보여요.",
        accent = Color(0xFF7E6CE0), isDoor = true,
    ),
    QuestScene(
        location = "교실", locationEmoji = "📚",
        npcName = "선생님", npcEmoji = "👩‍🏫",
        situation = "선생님이 오늘 쓸 준비물을 챙겨 건네주세요.",
        line = "이 준비물 받으렴. 오늘도 힘내자!",
        task = "선생님께 '고마워요'라고 마음을 전하세요.",
        requiredLabel = "고마워", requiredPrompt = "고마워요",
        success = "선생님이 흐뭇하게 미소 지어요.",
        accent = Color(0xFF43A047),
    ),
    QuestScene(
        location = "급식실 가는 길", locationEmoji = "🍚",
        npcName = "지우", npcEmoji = "🧒",
        situation = "점심시간, 짝꿍 지우가 배를 쓰다듬으며 말해요.",
        line = "배고프다… 우리 밥 먹으러 가자!",
        task = "'가다'를 수어로 표현해 함께 급식실로 가요.",
        requiredLabel = "가다", requiredPrompt = "가다",
        success = "지우와 함께 신나게 급식을 받으러 가요.",
        accent = Color(0xFFED9B4D),
    ),
    QuestScene(
        location = "급식실 식탁", locationEmoji = "🍽️",
        npcName = "지우", npcEmoji = "🧒",
        situation = "먹음직스러운 급식이 식판 가득 담겼어요.",
        line = "많이 담았어, 맛있게 먹자!",
        task = "'먹다'를 수어로 표현해 점심을 즐겨요.",
        requiredLabel = "먹다", requiredPrompt = "먹다",
        success = "둘이 마주 보며 맛있게 점심을 먹어요.",
        accent = Color(0xFFED744D),
    ),
    QuestScene(
        location = "운동장", locationEmoji = "🌳",
        npcName = "민준", npcEmoji = "🧑‍🎓",
        situation = "오후 수업이 끝나고, 민준이가 걱정스레 물어봐요.",
        line = "너 오늘 좀 지쳐 보여. 괜찮아?",
        task = "'피곤해요'라고 표현해 솔직한 마음을 전하세요.",
        requiredLabel = "피곤하다", requiredPrompt = "피곤해요",
        success = "민준이가 어깨를 토닥이며 위로해 줘요.",
        accent = Color(0xFF2E9E8F),
    ),
    QuestScene(
        location = "학교 정문", locationEmoji = "🚪",
        npcName = null, npcEmoji = "🔒",
        situation = "하교 시간, 정문이 닫혀 있어요. 노을이 물들기 시작해요.",
        line = "안내판: 집에 '가다'를 표현하면 정문이 열립니다.",
        task = "'가다'를 수어로 표현해 정문을 여세요.",
        requiredLabel = "가다", requiredPrompt = "가다",
        success = "정문이 활짝 열리고 붉은 노을이 펼쳐져요.",
        accent = Color(0xFFE0794D), isDoor = true,
    ),
    QuestScene(
        location = "집 앞", locationEmoji = "🏡",
        npcName = "엄마", npcEmoji = "👩",
        situation = "집에 도착하니 엄마가 반갑게 마중 나와 있어요.",
        line = "우리 아이 왔구나! 오늘 하루 어땠어?",
        task = "엄마에게 '사랑해요'라고 표현하며 하루를 마무리해요.",
        requiredLabel = "사랑", requiredPrompt = "사랑해요",
        success = "엄마와 포근하게 안으며 하루가 따뜻하게 끝나요.",
        accent = Color(0xFFE05B8A),
    ),
)

class SimulationQuest {
    var index by mutableIntStateOf(0); private set
    var finished by mutableStateOf(false); private set
    var clearedCount by mutableIntStateOf(0); private set

    val total get() = SCHOOL_STORY.size
    val current get() = SCHOOL_STORY[index]

    fun advance() {
        clearedCount = (index + 1).coerceAtMost(total)
        if (index < total - 1) index++ else finished = true
    }

    fun reset() {
        index = 0
        finished = false
        clearedCount = 0
    }
}

@Composable
fun SimulationScreen(quest: SimulationQuest, onExit: () -> Unit) {
    val context = LocalContext.current
    val app = LocalAppState.current
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasCameraPermission = granted }

    LaunchedEffect(Unit) {
        if (quest.finished) quest.reset()
        if (!hasCameraPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
        // 스토리 완주 전이 때만 1회 기록
        var wasFinished = quest.finished
        snapshotFlow { quest.finished }.collect { fin ->
            if (fin && !wasFinished) app.recordGameResult("시뮬레이션", xpGain = quest.total * 30)
            wasFinished = fin
        }
    }

    val scene = quest.current
    val target = scene.requiredLabel

    // 스테이지가 바뀌면 인식 상태 초기화 (remember 키 = 현재 스테이지 index)
    var recognized by remember(quest.index) { mutableStateOf<String?>(null) }
    var recognizedProb by remember(quest.index) { mutableFloatStateOf(0f) }
    var bestConf by remember(quest.index) { mutableFloatStateOf(0f) }
    var solved by remember(quest.index) { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            // ===== 헤더 =====
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        color = Color(0xFF4A3AFF),
                        shape = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)
                    )
                    .statusBarsPadding()
                    .padding(start = 8.dp, end = 20.dp, top = 8.dp, bottom = 20.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = onExit) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = Color.White)
                                Text("게임", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Text(
                            "스테이지 ${quest.index + 1}/${quest.total}",
                            color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold
                        )
                    }
                    Column(modifier = Modifier.padding(start = 8.dp)) {
                        Text("학교생활", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Text("수어로 하루를 살아가는 스토리 RPG", color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { (quest.index).toFloat() / quest.total },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                            .height(8.dp),
                        color = Color(0xFF8CE765),
                        trackColor = Color.White.copy(alpha = 0.3f),
                        strokeCap = StrokeCap.Round
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 16.dp)
            ) {
                // ===== 장면(1인칭 시점) 뷰 =====
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(170.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    scene.accent.copy(alpha = 0.9f),
                                    scene.accent.copy(alpha = 0.55f),
                                    Color(0xFF1B1638)
                                )
                            )
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(24.dp))
                ) {
                    // 장소 라벨
                    Surface(
                        color = Color.Black.copy(alpha = 0.28f),
                        shape = RoundedCornerShape(bottomEnd = 16.dp, topStart = 24.dp),
                        modifier = Modifier.align(Alignment.TopStart)
                    ) {
                        Text(
                            "${scene.locationEmoji}  ${scene.location}",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }

                    // NPC / 오브젝트 (문 퍼즐이면 풀렸을 때 자물쇠 → 열림)
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(84.dp)
                                .background(Color.White.copy(alpha = 0.22f), CircleShape)
                                .border(2.dp, Color.White.copy(alpha = 0.5f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                if (scene.isDoor) (if (solved) "🔓" else "🔒") else scene.npcEmoji,
                                fontSize = 40.sp
                            )
                        }
                        if (scene.npcName != null) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Surface(
                                color = Color.Black.copy(alpha = 0.3f),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    scene.npcName,
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // ===== 나레이션 + 대사(비주얼노벨 스타일) =====
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xFF211D3A))
                        .border(1.dp, scene.accent.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
                        .padding(16.dp)
                ) {
                    Text(
                        scene.situation,
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.Top) {
                        Text(if (scene.npcName != null) "💬" else "📌", fontSize = 18.sp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            (if (scene.npcName != null) "\"${scene.line}\"" else scene.line),
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 22.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // ===== 미션 목표 =====
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            if (solved) Color(0xFFE0F2E9) else scene.accent.copy(alpha = 0.14f)
                        )
                        .border(
                            1.dp,
                            if (solved) Color(0xFF43A047) else scene.accent.copy(alpha = 0.4f),
                            RoundedCornerShape(16.dp)
                        )
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if (solved) "✅" else "🎯", fontSize = 22.sp)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            if (solved) "미션 성공!" else "미션",
                            color = if (solved) Color(0xFF2E7D5B) else scene.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (solved) scene.success else scene.task,
                            color = Color(0xFF2A2A33),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            lineHeight = 19.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // 제시 단어
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("표현할 단어  ", color = Color.Gray, fontSize = 14.sp)
                    Text(scene.requiredPrompt, color = Color.Black, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                }

                Spacer(modifier = Modifier.height(12.dp))

                // ===== 카메라 =====
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1.4f)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xFFDCD7CD)),
                    contentAlignment = Alignment.Center
                ) {
                    if (hasCameraPermission) {
                        SignRecognitionView(
                            modifier = Modifier.fillMaxSize(),
                            targetWord = target,
                            onPrediction = { label, prob ->
                                recognized = label
                                recognizedProb = prob
                                if (label == target && prob > bestConf) bestConf = prob
                                if (label == target && prob >= 0.6f) solved = true
                            }
                        )
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("카메라 권한이 필요합니다", color = Color.DarkGray, fontSize = 14.sp)
                            Spacer(modifier = Modifier.height(8.dp))
                            Button(
                                onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4A3AFF)),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("카메라 권한 허용", color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // ===== 인식 상태 배너 =====
                val accuracyPct = (bestConf * 100f).toInt()
                val bannerBg = if (solved) Color(0xFFE0F2E9) else Color(0xFFF3F1FB)
                val bannerBar = if (solved) Color(0xFF43A047) else scene.accent
                val bannerTitle = when {
                    solved -> "완벽해요!"
                    recognized != null -> "인식 중…"
                    else -> "손을 화면에 보여주세요"
                }
                val bannerBody = when {
                    solved -> "'${scene.requiredPrompt}' 동작을 정확히 인식했어요."
                    recognized != null -> "현재 인식: $recognized (${(recognizedProb * 100f).toInt()}%) · 정확도 $accuracyPct%"
                    else -> "카메라 앞에서 수어 동작을 시작하세요."
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(bannerBg)
                        .padding(16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .width(5.dp)
                                .height(40.dp)
                                .background(bannerBar, shape = RoundedCornerShape(3.dp))
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Column {
                            Text(
                                bannerTitle,
                                color = if (solved) Color(0xFF2E7D5B) else scene.accent,
                                fontSize = 16.sp, fontWeight = FontWeight.Bold
                            )
                            Text(bannerBody, color = Color(0xFF555555), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // ===== 다음 스테이지 =====
                Button(
                    onClick = { if (solved) quest.advance() },
                    enabled = solved,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF4A3AFF),
                        disabledContainerColor = Color(0xFFC3C7E8)
                    ),
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(vertical = 16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val label = when {
                        !solved && scene.isDoor -> "🔒 수어로 문을 여세요"
                        !solved -> "미션을 완료하세요"
                        quest.index == quest.total - 1 -> "이야기 마무리 ✨"
                        scene.isDoor -> "🔓 문을 열고 나아가기"
                        else -> "다음 이야기로 →"
                    }
                    Text(label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }

                Spacer(modifier = Modifier.height(8.dp))
            }
        }

        // ===== 완료 오버레이 =====
        if (quest.finished) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center
            ) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    shape = RoundedCornerShape(28.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("🎓", fontSize = 56.sp)
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("학교생활 완주!", color = Color.Black, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "하루 동안 ${quest.total}개의 상황에서\n수어로 대화를 완성했어요.",
                            color = Color.Gray, fontSize = 14.sp,
                            textAlign = TextAlign.Center, lineHeight = 20.sp
                        )
                        Spacer(modifier = Modifier.height(20.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            StatPill(value = "${quest.total}", label = "완료 상황", modifier = Modifier.weight(1f))
                            StatPill(value = "+${quest.total * 30}", label = "획득 XP", modifier = Modifier.weight(1f))
                        }
                        Spacer(modifier = Modifier.height(20.dp))
                        Button(
                            onClick = { quest.reset() },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4A3AFF)),
                            shape = RoundedCornerShape(16.dp),
                            contentPadding = PaddingValues(vertical = 16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("다시 플레이", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                        OutlinedButton(
                            onClick = onExit,
                            shape = RoundedCornerShape(16.dp),
                            border = androidx.compose.foundation.BorderStroke(1.5.dp, Color(0xFF4A3AFF)),
                            contentPadding = PaddingValues(vertical = 16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("게임 목록으로", color = Color(0xFF4A3AFF), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                    }
                }
            }
        }
    }
}

// ===== 오답노트: 건너뛴/틀린 단어 복습 =====
// 학습 중 건너뛴 단어들이 모여 있고, 여기서 다시 정확히 표현하면 노트에서 제거된다.
@Composable
fun WrongNoteScreen(session: LearningSession, onExit: () -> Unit) {
    val app = LocalAppState.current

    // 진입 시 오답 단어들로 세션 시작(진행 중/완료 상태가 아니면).
    LaunchedEffect(Unit) {
        if (!session.inProgress && !session.finished) {
            val words = app.wrongLabels.mapNotNull { lbl -> ALL_WORDS_SET.words.find { it.label == lbl } }
            if (words.isNotEmpty()) session.startWithWords(words)
        }
    }
    LaunchedEffect(session.finished) {
        if (session.finished) app.onLessonFinished("오답노트")
    }

    when {
        session.finished -> LearningResultView(
            session = session,
            onDone = { session.reset(); onExit() },
            onRestart = {
                session.reset()
                val words = app.wrongLabels.mapNotNull { lbl -> ALL_WORDS_SET.words.find { it.label == lbl } }
                if (words.isNotEmpty()) session.startWithWords(words)
            }
        )
        session.inProgress -> LearningActiveView(
            session = session,
            onPause = onExit,
            title = "오답노트",
            onWordCompleted = { word, conf ->
                app.recordWordLearned(conf)
                app.removeWrong(word.label)  // 정확히 표현 → 노트에서 제거
            },
            onWordSkipped = { /* 오답노트에서는 그대로 유지 */ }
        )
        else -> WrongNoteEmptyView(onExit = onExit)
    }
}

@Composable
private fun WrongNoteEmptyView(onExit: () -> Unit) {
    val pal = LocalAppPalette.current
    Column(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = Color(0xFF4A3AFF),
                    shape = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)
                )
                .statusBarsPadding()
                .padding(top = 8.dp, start = 16.dp, end = 16.dp, bottom = 28.dp)
        ) {
            Column {
                TextButton(onClick = onExit) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = Color.White)
                        Text("홈", color = Color.White, fontSize = 16.sp)
                    }
                }
                Column(modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text("오답노트", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Text("건너뛴 단어를 다시 복습해요", color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp)
                }
            }
        }
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("🎉", fontSize = 56.sp)
                Spacer(modifier = Modifier.height(12.dp))
                Text("복습할 단어가 없어요", color = pal.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("학습 중 건너뛴 단어가 여기 모여요", color = pal.textSecondary, fontSize = 14.sp)
                Spacer(modifier = Modifier.height(20.dp))
                Button(
                    onClick = onExit,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4A3AFF)),
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(horizontal = 32.dp, vertical = 14.dp)
                ) {
                    Text("홈으로", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }
        }
    }
}

// ===== 수어 익히기 =====
// 배울 단어를 목록에서 고르면 해당 단어의 수어 영상을 볼 수 있는 화면.
// selected == null 이면 단어 선택 목록, 단어를 고르면 영상 상세 화면으로 전환.
@Composable
fun SignLearnScreen(onBackClick: () -> Unit) {
    var selected by remember { mutableStateOf<WordItem?>(null) }

    val current = selected
    if (current == null) {
        SignLearnListView(
            onBackClick = onBackClick,
            onSelect = { selected = it }
        )
    } else {
        SignLearnDetailView(
            word = current,
            onBackToList = { selected = null }
        )
    }
}

// 수어 익히기 폴더(분류). 분류 기준은 난이도별 학습과 동일(기초/명사/동사).
private data class SignFolder(val label: String, val words: List<WordItem>)

private val SIGN_FOLDERS = listOf(
    SignFolder("전체 단어 보기", WORD_BANK + NOUN_BANK + VERB_BANK),
    SignFolder("기초 단어 보기", WORD_BANK),
    SignFolder("명사 단어 보기", NOUN_BANK),
    SignFolder("동사 단어 보기", VERB_BANK),
)

// 1) 배울 단어 선택 목록
@Composable
private fun SignLearnListView(onBackClick: () -> Unit, onSelect: (WordItem) -> Unit) {
    val pal = LocalAppPalette.current
    // 선택된 폴더(기본: 전체)
    var selectedFolder by remember { mutableStateOf(SIGN_FOLDERS.first().label) }
    val words = remember(selectedFolder) {
        (SIGN_FOLDERS.firstOrNull { it.label == selectedFolder } ?: SIGN_FOLDERS.first()).words
    }
    Column(modifier = Modifier.fillMaxSize()) {
        // 상단 헤더 (다른 화면과 동일한 디자인 시스템)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = Color(0xFF4A3AFF),
                    shape = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)
                )
                .statusBarsPadding()
                .padding(top = 24.dp, start = 16.dp, end = 16.dp, bottom = 32.dp)
        ) {
            Column {
                TextButton(onClick = onBackClick) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = Color.White)
                        Text("홈", color = Color.White, fontSize = 16.sp)
                    }
                }
                Column(modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text("수어 익히기", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Text("배울 단어를 골라 수어 영상을 확인해요", color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp)
                }
            }
        }

        // 폴더 선택 칩 (전체 / 기초 / 명사 / 동사)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SIGN_FOLDERS.forEach { folder ->
                val isSel = folder.label == selectedFolder
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isSel) Color(0xFF4A3AFF) else pal.chip)
                        .clickable { selectedFolder = folder.label }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        folder.label,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isSel) Color.White else pal.textSecondary,
                        maxLines = 1
                    )
                }
            }
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(words) { word ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(word) },
                    colors = CardDefaults.cardColors(containerColor = pal.card),
                    shape = RoundedCornerShape(18.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        // 수어 영상 썸네일 — 아바타 이미지 + 재생 배지
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1.2f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFFF7F2F2)),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                painter = painterResource(R.drawable.avatar_thumb),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .background(Color.White.copy(alpha = 0.85f), shape = CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    tint = Color(0xFF4A3AFF),
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            word.prompt, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                            color = pal.textPrimary, maxLines = 1
                        )
                        Text(word.category, fontSize = 12.sp, color = pal.textSecondary, maxLines = 1)
                    }
                }
            }
        }
    }
}

// 2) 선택한 단어의 수어 영상 상세
@Composable
private fun SignLearnDetailView(word: WordItem, onBackToList: () -> Unit) {
    val pal = LocalAppPalette.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = Color(0xFF4A3AFF),
                    shape = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)
                )
                .statusBarsPadding()
                .padding(top = 24.dp, start = 16.dp, end = 16.dp, bottom = 32.dp)
        ) {
            Column {
                TextButton(onClick = onBackToList) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = Color.White)
                        Text("목록", color = Color.White, fontSize = 16.sp)
                    }
                }
                Column(modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text(word.prompt, color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                    Text(word.category, color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp)
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Text("수어 영상", color = pal.textSecondary, fontSize = 14.sp, fontWeight = FontWeight.Medium)

            // 수어 영상 플레이어 — res/raw 의 아바타 영상을 반복 재생
            val videoName = wordVideoName(word.label)
            if (videoName != null) {
                SignVideoPlayer(
                    videoName = videoName,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                // 매핑된 영상이 없을 때만 안내 표시
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xFFDCD7CD)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("‘${word.prompt}’ 수어 영상 준비 중", color = Color.DarkGray, fontSize = 14.sp)
                }
            }

            // 단어 설명 카드
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = pal.card),
                shape = RoundedCornerShape(20.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text("이렇게 배워요", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = pal.textPrimary)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "영상을 보며 ‘${word.prompt}’의 손 모양과 움직임을 따라 해보세요. " +
                            "충분히 익혔다면 학습 탭에서 직접 수어로 표현해볼 수 있어요.",
                        fontSize = 14.sp,
                        color = pal.textSecondary
                    )
                }
            }
        }
    }
}

// res/raw 의 수어 영상을 VideoView 로 반복 재생하는 플레이어.
// 별도 미디어 라이브러리 없이 프레임워크 기본 VideoView 를 사용하며,
// 일시정지/재생과 배속(0.5x·0.75x·1x)을 지원한다.
@Composable
private fun SignVideoPlayer(videoName: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val pal = LocalAppPalette.current
    val resId = remember(videoName) {
        context.resources.getIdentifier(videoName, "raw", context.packageName)
    }
    if (resId == 0) return

    val uri = remember(resId) {
        Uri.parse("android.resource://${context.packageName}/$resId")
    }

    var player by remember { mutableStateOf<android.media.MediaPlayer?>(null) }
    var isPlaying by remember { mutableStateOf(true) }
    var speed by remember { mutableStateOf(1f) }

    // 현재 배속/재생 상태를 MediaPlayer 에 반영.
    // setPlaybackParams 는 일시정지 상태에서도 재생을 시작시키므로, 이후 상태를 맞춰준다.
    fun applyState(mp: android.media.MediaPlayer) {
        try {
            mp.playbackParams = mp.playbackParams.setSpeed(speed)
        } catch (_: Exception) {}
        try {
            if (isPlaying) { if (!mp.isPlaying) mp.start() }
            else { if (mp.isPlaying) mp.pause() }
        } catch (_: Exception) {}
    }

    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)   // 영상이 720x720 정사각형 → 검은 여백 없이 꽉 차게
                .clip(RoundedCornerShape(20.dp))
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    android.widget.VideoView(ctx).apply {
                        setVideoURI(uri)
                        setOnPreparedListener { mp ->
                            mp.isLooping = true
                            player = mp
                            applyState(mp)
                        }
                    }
                }
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 재생 컨트롤: 일시정지/재생 + 배속
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // 일시정지 / 재생 토글
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF4A3AFF))
                    .clickable {
                        isPlaying = !isPlaying
                        player?.let { applyState(it) }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) "일시정지" else "재생",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }

            Spacer(modifier = Modifier.width(4.dp))

            // 배속 칩
            listOf(0.5f, 0.75f, 1f).forEach { s ->
                val selected = speed == s
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) Color(0xFF4A3AFF) else pal.chip)
                        .clickable {
                            speed = s
                            player?.let { applyState(it) }
                        }
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (s == 1f) "1x" else "${s}x",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (selected) Color.White else pal.textSecondary
                    )
                }
            }
        }
    }
}

@Composable
fun BottomNavigationBar(currentScreen: Screen, onScreenSelected: (Screen) -> Unit) {
    NavigationBar(
        containerColor = LocalAppPalette.current.card,
        tonalElevation = 8.dp
    ) {
        NavigationBarItem(
            selected = currentScreen == Screen.Home,
            onClick = { onScreenSelected(Screen.Home) },
            icon = { Icon(Icons.Default.Home, contentDescription = "홈") },
            label = { Text("홈") },
            colors = NavigationBarItemDefaults.colors(
                selectedIconColor = Color(0xFF4A3AFF),
                selectedTextColor = Color(0xFF4A3AFF),
                indicatorColor = Color(0xFFE3E0FF)
            )
        )
        NavigationBarItem(
            selected = currentScreen == Screen.Learning || currentScreen == Screen.WordLearning ||
                currentScreen == Screen.LevelLearning || currentScreen == Screen.SentencePractice,
            onClick = { onScreenSelected(Screen.Learning) },
            icon = { Icon(Icons.Default.PlayArrow, contentDescription = "학습") },
            label = { Text("학습") },
            colors = NavigationBarItemDefaults.colors(
                selectedIconColor = Color(0xFF4A3AFF),
                selectedTextColor = Color(0xFF4A3AFF),
                indicatorColor = Color(0xFFE3E0FF)
            )
        )
        NavigationBarItem(
            selected = currentScreen == Screen.SignLearn,
            onClick = { onScreenSelected(Screen.SignLearn) },
            icon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = "수어 익히기") },
            label = { Text("수어 익히기") },
            colors = NavigationBarItemDefaults.colors(
                selectedIconColor = Color(0xFF4A3AFF),
                selectedTextColor = Color(0xFF4A3AFF),
                indicatorColor = Color(0xFFE3E0FF)
            )
        )
        NavigationBarItem(
            selected = currentScreen == Screen.Game || currentScreen == Screen.WordFishing ||
                currentScreen == Screen.Simulation,
            onClick = { onScreenSelected(Screen.Game) },
            icon = { Icon(Icons.Default.Build, contentDescription = "게임") },
            label = { Text("게임") },
            colors = NavigationBarItemDefaults.colors(
                selectedIconColor = Color(0xFF4A3AFF),
                selectedTextColor = Color(0xFF4A3AFF),
                indicatorColor = Color(0xFFE3E0FF)
            )
        )
        NavigationBarItem(
            selected = currentScreen == Screen.Profile || currentScreen == Screen.ProfileSettings,
            onClick = { onScreenSelected(Screen.Profile) },
            icon = { Icon(Icons.Default.AccountCircle, contentDescription = "프로필") },
            label = { Text("프로필") },
            colors = NavigationBarItemDefaults.colors(
                selectedIconColor = Color(0xFF4A3AFF),
                selectedTextColor = Color(0xFF4A3AFF),
                indicatorColor = Color(0xFFE3E0FF)
            )
        )
    }
}

// 티어 앰블럼 원형 배지 (링 + 글자)
@Composable
fun TierEmblemCircle(emblem: TierEmblem, size: Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(emblem.bg)
            .border(width = size * 0.055f, color = emblem.ring, shape = CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            emblem.letter,
            color = emblem.text,
            fontSize = (size.value * 0.42f).sp,
            fontWeight = FontWeight.Bold
        )
    }
}

// 프로필 아바타: 설정에 따라 앰블럼 또는 사진을 표시
@Composable
fun ProfileAvatar(profile: ProfileData, size: Dp) {
    val uri = profile.photoUri
    if (!profile.useEmblem && uri != null) {
        AsyncImage(
            model = uri,
            contentDescription = "프로필 사진",
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(size).clip(CircleShape)
        )
    } else {
        TierEmblemCircle(tierEmblemFor(profile.tier), size)
    }
}

@Composable
fun ProfileScreen(profile: ProfileData, onSettingsClick: () -> Unit, onBackClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = Color(0xFF4A3AFF),
                    shape = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)
                )
                .statusBarsPadding()
                .padding(top = 24.dp, bottom = 32.dp)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onBackClick) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = Color.White)
                            Text("홈", color = Color.White, fontSize = 16.sp)
                        }
                    }
                    IconButton(onClick = onSettingsClick) {
                        Icon(Icons.Default.Build, contentDescription = "설정", tint = Color.White)
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                // 아바타(앰블럼 또는 사진) 탭 → 설정 화면으로 이동
                Box(
                    modifier = Modifier
                        .size(80.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onSettingsClick)
                ) {
                    ProfileAvatar(profile = profile, size = 80.dp)
                }
                Surface(
                    modifier = Modifier.padding(top = 8.dp),
                    color = Color.Black.copy(alpha = 0.3f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(profile.tier, color = Color.White, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                }
                Spacer(modifier = Modifier.height(12.dp))
                Text(profile.name, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text("${profile.currentXp} / ${profile.targetXp} XP - 다음 티어까지", color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp)
                Spacer(modifier = Modifier.height(12.dp))
                LinearProgressIndicator(
                    progress = { profile.xpProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 32.dp)
                        .height(8.dp),
                    color = Color(0xFF8CE765),
                    trackColor = Color.White.copy(alpha = 0.3f),
                    strokeCap = StrokeCap.Round
                )
                Spacer(modifier = Modifier.height(24.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    // 스탯 탭 → 설정에서 수정 가능
                    ProfileStatItem(profile.streakDays, "연속학습", onClick = onSettingsClick)
                    ProfileStatItem(profile.learnedWords, "학습 단어", onClick = onSettingsClick)
                    ProfileStatItem("${profile.accuracy}%", "평균 정확도", onClick = onSettingsClick)
                }
            }
        }
        val pal = LocalAppPalette.current
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            Column {
                Text("이번 주 학습", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = pal.textPrimary)
                Spacer(modifier = Modifier.height(12.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = pal.card),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        val achieved = profile.weekAchieved
                        Text(
                            if (achieved == 7) "풀 스트릭 달성" else "이번 주 $achieved/7일 학습",
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = pal.textPrimary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text("요일을 눌러 학습 여부를 표시하세요", fontSize = 12.sp, color = Color.LightGray)
                        Spacer(modifier = Modifier.height(16.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            val days = listOf("월", "화", "수", "목", "금", "토", "일")
                            days.forEachIndexed { i, day ->
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    // 요일 원 탭 → 학습 여부 토글
                                    val studied = profile.weekStreak(i)
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(CircleShape)
                                            .clickable { profile.toggleStudyDay(i) }
                                            .background(
                                                if (studied) Color(0xFFFF7043)
                                                else Color.LightGray.copy(alpha = 0.3f),
                                                shape = CircleShape
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            day,
                                            color = if (studied) Color.White else Color.Gray,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Column {
                Text("나의 기록", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = pal.textPrimary)
                Spacer(modifier = Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    RecordCard("단어 낚시 최고 점수", "${profile.bestScore}점", Modifier.weight(1f), onClick = onSettingsClick)
                    RecordCard("롤플레잉 최고 점수", "0점", Modifier.weight(1f), onClick = onSettingsClick)
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    RecordCard("평균 정확도", "${profile.accuracy}%", Modifier.weight(1f), onClick = onSettingsClick)
                    RecordCard("완료한 학습", "${profile.completedLessons}개", Modifier.weight(1f), onClick = onSettingsClick)
                }
            }
        }
    }
}

@Composable
fun ProfileStatItem(value: String, label: String, onClick: () -> Unit = {}) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(4.dp)
    ) {
        Box(
            modifier = Modifier.size(70.dp).background(Color.White.copy(alpha = 0.2f), shape = CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(value, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(label, color = Color.White, fontSize = 12.sp)
    }
}

@Composable
fun RecordCard(label: String, value: String, modifier: Modifier = Modifier, onClick: () -> Unit = {}) {
    val pal = LocalAppPalette.current
    Card(
        modifier = modifier,
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = pal.card),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(
            modifier = Modifier.padding(20.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(label, color = pal.textSecondary, fontSize = 14.sp)
            Spacer(modifier = Modifier.height(8.dp))
            Text(value, color = Color(0xFF4A3AFF), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun ProfileSettingsScreen(profile: ProfileData, onBackClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = Color(0xFF4A3AFF),
                    shape = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)
                )
                .statusBarsPadding()
                .padding(top = 24.dp, bottom = 24.dp)
        ) {
            Column {
                TextButton(onClick = onBackClick, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = Color.White)
                        Text("프로필", color = Color.White, fontSize = 16.sp)
                    }
                }
                Text("설정", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            }
        }
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(24.dp))

            // 사진 선택 런처 (시스템 포토 피커)
            val photoPicker = rememberLauncherForActivityResult(
                ActivityResultContracts.PickVisualMedia()
            ) { uri: Uri? ->
                if (uri != null) {
                    profile.photoUri = uri
                    profile.useEmblem = false // 사진 선택 시 자동으로 사진 표시로 전환
                }
            }

            // 아바타 (앰블럼 또는 사진)
            Box(contentAlignment = Alignment.BottomEnd) {
                ProfileAvatar(profile = profile, size = 100.dp)
                // 사진 추가 버튼 (카메라 아이콘)
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF4A3AFF))
                        .border(2.dp, Color.White, CircleShape)
                        .clickable {
                            photoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Add, contentDescription = "사진 추가", tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(profile.name, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = LocalAppPalette.current.textPrimary)
            Spacer(modifier = Modifier.height(24.dp))

            // 1. 프로필 이미지: 앰블럼 / 사진 선택 (옵션 6-1)
            SettingsSectionCard("프로필 이미지") {
                Text("프로필에 표시할 이미지를 선택하세요", fontSize = 12.sp, color = Color.Gray)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ImageModeChip(
                        label = "앰블럼(티어)",
                        selected = profile.useEmblem,
                        modifier = Modifier.weight(1f),
                        onClick = { profile.useEmblem = true }
                    )
                    ImageModeChip(
                        label = "내 사진",
                        selected = !profile.useEmblem,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            if (profile.photoUri != null) {
                                profile.useEmblem = false
                            } else {
                                photoPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            }
                        }
                    )
                }
                TextButton(
                    onClick = {
                        photoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }
                ) {
                    Text(
                        if (profile.photoUri == null) "사진 선택" else "사진 변경",
                        color = Color(0xFF4A3AFF),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))

            // 2. 기본 정보 (수정 가능한 개인 정보만)
            SettingsSectionCard("기본 정보") {
                EditField("이름", profile.name) { profile.name = it }
                EditField("아이디", profile.userId) { profile.userId = it }
                EditField("웹사이트", profile.website) { profile.website = it }
                EditField("오늘의 한마디", profile.todayQuote) { profile.todayQuote = it }
            }
            Spacer(modifier = Modifier.height(16.dp))

            // 3. 학습 정보 (시스템 값 → 읽기 전용, 임의 수정 불가)
            SettingsSectionCard("학습 정보 (수정 불가)") {
                InfoRow("티어", profile.tier)
                InfoRow("현재 XP", "${profile.currentXp} / ${profile.targetXp}")
                InfoRow("연속학습", "${profile.streakDays}일")
                InfoRow("학습 단어", "${profile.learnedWords}개")
                InfoRow("평균 정확도", "${profile.accuracy}%")
                InfoRow("최고 점수", "${profile.bestScore}점")
                InfoRow("완료한 학습", "${profile.completedLessons}개")
            }
            Spacer(modifier = Modifier.height(16.dp))

            // 4. 환경설정 (토글) — 모두 즉시 적용 + 영구 저장
            SettingsSectionCard("환경설정") {
                SettingToggleRow("다크 모드", "화면을 어두운 테마로 표시", profile.darkMode) { profile.darkMode = it }
                SettingToggleRow("손쉬운 사용", "글씨를 크게 표시", profile.accessibility) { profile.accessibility = it }
                SettingToggleRow("계정 비공개", "다른 사용자에게 프로필 숨김", profile.accountPrivate) { profile.accountPrivate = it }
                SettingToggleRow("알림", "학습 리마인더 받기", profile.notifications) { profile.notifications = it }
            }

            TextButton(onClick = {}, modifier = Modifier.padding(top = 8.dp)) {
                Text("로그아웃", color = Color.Red, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.height(40.dp))
        }
    }
}

// 읽기 전용 정보 행 (라벨 + 값, 수정 불가)
@Composable
private fun InfoRow(label: String, value: String) {
    val pal = LocalAppPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 14.sp, color = pal.textSecondary)
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = pal.textPrimary)
    }
}

// 앰블럼/사진 선택 칩
@Composable
private fun ImageModeChip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        modifier = modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick),
        color = if (selected) Color(0xFF4A3AFF) else Color(0xFFF0EEE8),
        shape = RoundedCornerShape(12.dp)
    ) {
        Text(
            label,
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            color = if (selected) Color.White else Color.Gray,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp
        )
    }
}

// 라벨이 붙은 편집 가능한 입력 필드
@Composable
private fun EditField(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    numeric: Boolean = false,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        keyboardOptions = if (numeric) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Color(0xFF4A3AFF),
            focusedLabelColor = Color(0xFF4A3AFF),
            cursorColor = Color(0xFF4A3AFF)
        )
    )
}

// ON/OFF 토글 행 (부제 optional)
@Composable
private fun SettingToggleRow(label: String, subtitle: String = "", checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val pal = LocalAppPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, fontSize = 14.sp, color = pal.textPrimary)
            if (subtitle.isNotEmpty()) {
                Text(subtitle, fontSize = 11.sp, color = pal.textSecondary)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Color(0xFF4A3AFF),
                uncheckedTrackColor = Color.LightGray.copy(alpha = 0.4f)
            )
        )
    }
}

// 제목 + 흰색 카드로 감싸는 설정 섹션
@Composable
private fun SettingsSectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    val pal = LocalAppPalette.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            title,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = pal.textSecondary,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = pal.card),
            shape = RoundedCornerShape(24.dp)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                content = content
            )
        }
    }
}

// 프리뷰용: 실제 prefs 기반 ProfileData 를 만들어 CompositionLocal 로 제공.
@Composable
private fun PreviewShell(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val app = remember {
        ProfileData(context.getSharedPreferences("slingo_prefs_preview", android.content.Context.MODE_PRIVATE))
    }
    SLingoTheme {
        CompositionLocalProvider(
            LocalAppState provides app,
            LocalAppPalette provides LightPalette
        ) {
            content()
        }
    }
}

@Preview(showBackground = true)
@Composable
fun MainScreenPreview() {
    PreviewShell { MainScreen() }
}

@Preview(showBackground = true)
@Composable
fun LearningScreenPreview() {
    PreviewShell {
        LearningScreen(session = remember { LearningSession() }, onBackClick = {})
    }
}

@Preview(showBackground = true)
@Composable
fun RecentlyUsedScreenPreview() {
    PreviewShell {
        RecentlyUsedScreen(onBackClick = {})
    }
}

@Preview(showBackground = true)
@Composable
fun ProfileScreenPreview() {
    PreviewShell {
        ProfileScreen(profile = LocalAppState.current, onSettingsClick = {}, onBackClick = {})
    }
}

@Preview(showBackground = true)
@Composable
fun ProfileSettingsScreenPreview() {
    PreviewShell {
        ProfileSettingsScreen(profile = LocalAppState.current, onBackClick = {})
    }
}
