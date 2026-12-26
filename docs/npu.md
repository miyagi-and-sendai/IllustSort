# 직접 빌드하기

릴리스의 `IllustSort.apk`는 CPU만 씁니다. 스냅드래곤 NPU를 쓰려면 컴퓨터에서 앱을 직접 빌드해야 합니다. 필요한 Qualcomm 라이브러리는 이 저장소와 릴리스의 APK에 들어 있지 않습니다.

## 지원 기종

앱은 안드로이드 11 이상에서 실행됩니다. NPU용으로는 스냅드래곤 8 Gen 2, 8 Gen 3, 8 Elite, 8 Elite Gen 5의 라이브러리를 넣습니다. 실제로는 최신 휴대폰 한 대에서만 시험했고, 그 휴대폰에서는 그림 한 장에 약 0.07초가 걸렸습니다.

## Qualcomm의 이용 조건

`-Pnpu`를 붙여 빌드하면 Gradle이 Maven Central에서 Qualcomm 라이브러리를 컴퓨터로 받습니다. 받기 전에 [Qualcomm의 이용 조건](https://repo1.maven.org/maven2/com/qualcomm/qti/qnn-runtime/2.42.0/)(`qnn-runtime-2.42.0.aar` 안의 `LICENSE.pdf`)을 읽어 주세요. 내려받거나 쓰면 조건에 동의한 것으로 봅니다.

빌드한 앱을 다른 사람에게 나눠 주려면 이 조건을 직접 읽고 동의해야 합니다. 나눠 준 사람이 Qualcomm의 손해까지 책임지는 조항이 있습니다. 이 저장소의 MIT 라이선스는 IllustSort의 코드에만 적용됩니다.

## 준비하기

- Git, Python 3.12 이상
- JDK 17. `java -version`에 다른 버전이 나오면 `JAVA_HOME`을 JDK 17의 경로로 지정하세요.
- Android SDK의 Platform 36과 Build Tools 35.0.0. [Android Studio](https://developer.android.com/studio)의 SDK Manager에서 받을 수 있습니다. 케이블로 설치하려면 Platform-Tools도 받으세요.

## 빌드하기

아래 명령은 Linux에서 확인했습니다. macOS에서는 `ANDROID_HOME`을 보통 `$HOME/Library/Android/sdk`로 바꾸면 됩니다. SDK를 다른 곳에 두었다면 그 경로를 적으세요. 모델과 라이브러리를 받으므로 인터넷 연결이 필요합니다.

```sh
git clone https://github.com/miyagi-and-sendai/IllustSort.git
cd IllustSort

# 그림을 비교하는 모델 준비
python3 -m venv .venv
.venv/bin/python -m pip install -r tools/requirements.txt
.venv/bin/python tools/prepare.py .local/models

# NPU용 앱 빌드
export ANDROID_HOME="$HOME/Android/Sdk"
./gradlew assembleDebug -Pnpu
```

끝나면 `app/build/outputs/apk/debug/app-debug.apk`가 생깁니다. NPU 없이 빌드하려면 마지막 명령에서 `-Pnpu`를 빼세요. 모델 준비는 [개발 메모](development.md#모델-다시-만들기)에 더 자세히 있습니다.

## 휴대폰에 설치하기

직접 빌드한 앱은 그 컴퓨터의 개발용 키로 서명됩니다. 서명이 달라서 릴리스에서 받은 IllustSort 위에는 설치할 수 없습니다.

**기존 앱을 지우면 고른 앨범, 직접 지정한 내용, 이동 기록이 사라집니다.** 기록을 지키려면 앱 ID를 바꿔 다시 빌드하고 따로 설치하세요.

```sh
echo "applicationId=app.illustsort.npu" > .local/app.properties
./gradlew assembleDebug -Pnpu
```

따로 설치한 앱은 기록을 이어받지 않으므로 앨범부터 새로 골라야 합니다. 두 앱이 같은 그림을 정리하지 않도록 기존 앱의 **홈** 탭에서 **일시 정지**를 눌러 주세요.

USB 디버깅을 켠 휴대폰을 연결하고 아래 명령으로 설치합니다. APK 파일을 휴대폰으로 옮겨 눌러도 됩니다.

```sh
"$ANDROID_HOME/platform-tools/adb" install -r app/build/outputs/apk/debug/app-debug.apk
```

나중에 새로 빌드해서 덮어 설치하려면 같은 키가 필요합니다. 처음 빌드한 컴퓨터의 `~/.android/debug.keystore`를 보관해 두세요. 개인 서명 키와 설치 파일, 모델 파일은 Git에서 제외됩니다.

## NPU 켜기

앱에서 갤러리를 연결한 뒤 **설정 → NPU 가속 → 시험 후 적용**을 누릅니다. CPU와 계산 결과가 비슷하고 5% 이상 빠른 모델만 NPU로 계산합니다. 시험에 갤러리 사진은 쓰지 않습니다. 오류가 나면 CPU로 돌아옵니다.
