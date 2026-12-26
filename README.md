# IllustSort

새로 저장한 그림을 캐릭터나 작품별 앨범으로 옮겨 주는 안드로이드 앱입니다.

<img src="docs/start.png" width="240" alt="IllustSort 첫 화면">

이미 나눠 둔 앨범의 그림과 비교해서 어디에 넣을지 정합니다. 확실하지 않은 그림은 옮기지 않고 검토 목록에 남깁니다. 옮긴 그림은 이동 기록에서 되돌릴 수 있습니다. 분석은 휴대폰 안에서 하고, 앱에 인터넷 권한이 없습니다.

## 설치

안드로이드 11 이상이 필요합니다.

1. [IllustSort.apk](https://github.com/miyagi-and-sendai/IllustSort/releases/latest/download/IllustSort.apk)를 받아 설치합니다. 약 155MB입니다.
2. 앱에서 갤러리를 연결하고 참고할 앨범을 고릅니다.
3. 그림을 자동으로 옮기려면 자동 이동 권한을 켭니다. 켜지 않으면 추천만 합니다.

업데이트할 때는 기존 앱을 지우지 말고 덮어 설치하세요. 지우면 고른 앨범과 이동 기록이 사라집니다.

사용법은 [사용 설명서](docs/guide.md)에 있습니다.

## NPU로 쓰려면 직접 빌드하기

릴리스의 APK는 CPU만 씁니다. 스냅드래곤 NPU를 쓰려면 직접 빌드해야 합니다. JDK 17, Python 3.12 이상, Android SDK가 필요합니다.

```sh
git clone https://github.com/miyagi-and-sendai/IllustSort.git
cd IllustSort
python3 -m venv .venv
.venv/bin/python -m pip install -r tools/requirements.txt
.venv/bin/python tools/prepare.py .local/models
export ANDROID_HOME="$HOME/Android/Sdk"
./gradlew assembleDebug -Pnpu
```

`app/build/outputs/apk/debug/app-debug.apk`를 설치한 뒤 설정의 NPU 가속에서 시험 후 적용을 누릅니다. 서명이 달라서 릴리스 APK 위에는 덮어 설치할 수 없습니다.

빌드하면 Qualcomm 라이브러리를 내려받게 되며 [Qualcomm의 이용 조건](https://repo1.maven.org/maven2/com/qualcomm/qti/qnn-runtime/2.42.0/)이 적용됩니다. 지원 기종과 주의할 점은 [직접 빌드하기](docs/npu.md)에 있습니다.

## 라이선스

코드는 [MIT](LICENSE)입니다. AI 모델과 라이브러리는 [각자의 라이선스](app/src/main/assets/licenses/NOTICE.txt)를 따르며, CCIP 모델에는 [사용 제한](app/src/main/assets/licenses/OpenRAIL-M.txt)이 있습니다.
