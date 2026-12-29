# Multichat Java

[![CI](https://github.com/lukemin-dev/multichat-java/actions/workflows/ci.yml/badge.svg)](https://github.com/lukemin-dev/multichat-java/actions/workflows/ci.yml)

여러 명이 함께 접속하는 터미널 채팅 프로그램입니다. Java 소켓과 스레드로 만들었고 외부 라이브러리는 쓰지 않았습니다.

2023년에 수업 과제로 만들면서 긴 메시지가 잘리는 문제를 겪었습니다. 그때 고친 방법으로 2026년에 다시 작성한 코드입니다.

## 실행

JDK 17 이상이 필요합니다.

```bash
# 서버
./scripts/run-server.sh 5000

# 다른 터미널에서 접속
./scripts/run-client.sh 127.0.0.1 5000 gyumin
./scripts/run-client.sh 127.0.0.1 5000 guest
```

gyumin으로 접속한 화면은 이렇습니다.

```text
Connected as gyumin. Type /quit to leave.
* gyumin joined the chat
gyumin: hello
* guest joined the chat
guest: 안녕하세요
* whisper from guest to gyumin: 잠깐 얘기해요
* connected users: guest, gyumin
* guest left the chat
```

| 입력 | 하는 일 |
|---|---|
| `/users` | 접속한 사람 목록을 봅니다 |
| `/whisper gyumin 잠깐 얘기해요` | gyumin에게만 보냅니다. 보낸 사람과 받는 사람의 화면에만 나옵니다 |
| `/quit` | 나갑니다 |

`/`로 시작하는데 없는 명령이면 보내지 않고 알려 줍니다. 귓속말을 `/wisper`처럼 잘못 쳐도 다른 사람에게 보이지 않습니다.

한 닉네임은 한 명만 쓸 수 있습니다. 누가 쓰고 있는 닉네임으로 접속하면 아래처럼 알려 주고 끝납니다. 다른 닉네임으로 다시 접속하면 됩니다.

```text
! nickname gyumin is already in use
```

네트워크가 갑자기 끊긴 사람은 30초쯤 지나면 나간 것으로 처리합니다. 그 뒤에는 쓰던 닉네임으로 다시 접속할 수 있습니다. 글을 쓰지 않고 보고만 있는 사람은 끊기지 않습니다.

터미널을 Ctrl+S로 멈춰 두면 그동안 온 메시지가 쌓입니다. 너무 많이 쌓여 메시지 하나를 5초 넘게 보내지 못하면 서버가 그 사람만 끊습니다. 그때까지는 다른 사람의 대화도 잠깐 멈춥니다.

테스트는 `./scripts/test.sh`로 돌립니다. PR을 열거나 `main`에 올리면 GitHub Actions에서도 같은 테스트가 돌아갑니다.

## 메시지가 잘리던 문제

TCP는 보낸 단위 그대로 도착한다고 보장하지 않습니다. 한 번 보낸 메시지가 둘로 나뉘어 오기도 하고, 두 메시지가 붙어서 오기도 합니다. 처음에는 받은 만큼 바로 처리해서 글자가 잘리거나 깨졌습니다.

그래서 메시지 앞에 길이를 적어 보냅니다.

```text
[길이 4바이트][내용]
```

받는 쪽은 앞의 4바이트를 먼저 읽고, 적힌 길이만큼 다 모일 때까지 기다린 뒤에 처리합니다. 내용에는 메시지 종류, 보낸 사람, 본문이 들어갑니다. 보낸 사람과 본문은 줄바꿈이 섞여도 깨지지 않게 Base64로 바꿔 보냅니다. 코드는 [`MessageCodec.java`](./src/main/java/dev/lukemin/multichat/protocol/MessageCodec.java)에 있습니다.

한 번에 보낼 수 있는 글은 약 48KB, 한글로 16,000자 정도입니다. 더 길면 보내지 않고 `! message is too long`이라고 알려 줍니다.

## 여러 명이 동시에 쓸 때

접속한 사람마다 스레드를 하나씩 맡깁니다. 여러 명이 한꺼번에 보내면 어느 연결에서 문제가 났는지 찾기 어려워서, 로그에 시간과 스레드 이름, 이벤트 종류를 같이 남깁니다.

```text
2026-12-22 16:59:39 [main] START        chat server listening on port 5000
2026-12-22 16:59:42 [pool-1-thread-1] JOIN         gyumin joined from /127.0.0.1:51068
2026-12-22 16:59:44 [pool-1-thread-2] JOIN         guest joined from /127.0.0.1:51080
2026-12-22 16:59:48 [pool-1-thread-2] LEAVE        guest left
```

## 코드

| 파일 | 하는 일 |
|---|---|
| `server/ChatServer.java` | 접속을 받고, 온 메시지를 모두에게 또는 한 사람에게 보냅니다 |
| `server/ClientSession.java` | 접속한 사람 한 명을 맡습니다 |
| `client/ChatClient.java` | 입력을 보내고, 받은 메시지를 화면에 띄웁니다 |
| `protocol/MessageCodec.java` | 메시지를 바이트로 바꾸고 다시 되돌립니다 |

메시지 하나가 어떤 순서로 지나가는지는 [코드 설명](./docs/code-walkthrough.md)에 적었습니다.

## 아직 못 한 것

- 연결이 끊겼을 때 자동으로 다시 접속하는 기능. 지금은 직접 다시 실행해야 합니다.
- 채팅방 나누기
- 읽지 않는 사람을 기다리지 않고 나머지에게 바로 보내는 기능. 지금은 한 명을 끊을 때까지 모두가 6초쯤 기다리고, 여러 명이면 그만큼 더 걸립니다. 사람마다 보낼 메시지를 따로 쌓아 두는 방법을 생각하고 있습니다.
- 많은 사람이 한꺼번에 접속하는 시험. 한 명당 스레드를 하나씩 쓰는 구조라 사람이 늘면 버거울 수 있어서, NIO로 바꾸는 방법도 살펴보려 합니다.
