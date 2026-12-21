# 수다 (SLingo) — 실시간 수어 학습 앱 (Android)

<img src="app/src/main/slingo-playstore.png" width="120" alt="수다 앱 아이콘">

카메라로 수어 동작을 인식해 바로 피드백을 주는 수어 학습 앱입니다. 인식 모델은 [slingo-python](https://github.com/kmshyun/slingo-python)에서 학습한 BiLSTM을 **TFLite나 ONNX 없이 순수 Kotlin으로 재구현**해 온디바이스로 돌립니다.

- 제72회 전국과학전람회 산업과 에너지 부문 장려상
- 3인 팀 프로젝트 중 앱 개발 담당

## 주요 기능

- **실시간 인식 피드백**: 제시된 단어를 수어로 하면 정확도와 XP를 즉시 표시
- **학습**: 난이도별 단어 학습, 문장 연습, 아바타 시범 영상
- **게임**: 단어 낚시(떨어지는 단어를 수어로 맞히기), 시뮬레이션, 롤플레잉
- **동기 부여**: XP와 티어, 연속 학습 기록, 오답노트

## 인식 파이프라인

```
CameraX 프레임 → MediaPipe Tasks (hand_landmarker / pose_landmarker)
→ SignFeatureExtractor.kt (139차원 특징, Python과 같은 순서)
→ SignModel.kt (2층 BiLSTM + LayerNorm + Linear, 순수 Kotlin forward)
→ 32개 단어 중 예측 + 확률
```

| 파일 | 역할 |
| --- | --- |
| `SignCamera.kt` | 카메라 입력, 랜드마크 추출 |
| `SignFeatureExtractor.kt` | 139차원 특징 생성 |
| `SignModel.kt` | BiLSTM 추론 엔진 (`assets/sign_lstm.bin`, `sign_model.json` 로드) |
| `MainActivity.kt` | Jetpack Compose UI 전체 |
| `Notifier.kt` | 학습 알림 |
| `AppState.kt` | 학습 기록, 티어, 오답 저장 |

## 결과

스마트폰 전면 카메라 환경에서 제시 단어를 **87%** 정확도로 인식했습니다. 처음에는 웹캠 데이터로 학습한 모델이 앱에서 불안정했고, 모바일 환경에서 데이터셋을 다시 만들어 재학습해 해결했습니다.

## 빌드

Android Studio에서 열어 실행합니다. 카메라 권한이 필요합니다. minSdk 24, targetSdk 36, Kotlin + Jetpack Compose.

## 모델 갱신

[slingo-python](https://github.com/kmshyun/slingo-python)에서 학습한 뒤 `code/export_sign_model.py`를 실행하면 `app/src/main/assets/`의 `sign_lstm.bin`, `sign_model.json`이 새로 만들어집니다.

## 개발 방식

앱 설계와 기능 기획, 모델 이식 구조는 직접 정했고, 일부 코드 구현과 디버깅에 생성형 AI 도구의 도움을 받았습니다.
