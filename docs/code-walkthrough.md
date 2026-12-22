# 코드 설명

메시지 하나가 어떤 순서로 지나가는지 적은 문서입니다. 코드를 처음 볼 때 이 순서대로 따라가면 됩니다.

## 전체 순서

```text
입력 → ChatClient → MessageCodec → ClientSession → ChatServer → 모든 ChatClient
```

1. `ChatServer`가 포트를 열고 접속을 기다립니다.
2. `ChatClient`가 접속해서 닉네임이 담긴 `JOIN` 메시지를 보냅니다.
3. 서버는 접속한 사람마다 `ClientSession`을 만들어 스레드 하나에 맡깁니다.
4. 사용자가 글을 쓰면 `ChatClient`가 `CHAT` 메시지로 보냅니다.
5. `ClientSession`이 읽어서 `ChatServer`에 넘기고, 서버가 모두에게 보냅니다.
6. 각 `ChatClient`가 받아서 화면에 띄웁니다.

## 서버: ChatServer, ClientSession

`ChatServer`에서 볼 곳은 두 줄입니다.

```java
Socket socket = serverSocket.accept();
clientPool.submit(new ClientSession(this, socket));
```

접속이 올 때까지 기다렸다가, 오면 `ClientSession`에 맡기고 바로 다음 접속을 기다립니다. 그래서 한 사람의 입력을 기다리는 동안 다른 사람이 막히지 않습니다.

접속자 목록은 `ConcurrentHashMap.newKeySet()`에 담습니다. 여러 스레드가 동시에 넣고 빼기 때문에 일반 `HashSet`을 쓰면 안 됩니다.

`ClientSession`은 한 사람이 들어와서 나갈 때까지를 맡습니다. 첫 메시지가 `JOIN`이 아니면 오류를 보내고 끊습니다. 그다음부터는 메시지를 계속 읽다가 `/users`가 오면 그 사람에게만 접속자 목록을 보내고, 나머지는 모두에게 보냅니다.

## 클라이언트: ChatClient

입력을 보내는 일과 받은 메시지를 띄우는 일을 같이 해야 합니다. 받는 쪽을 별도 스레드로 돌려서, 글을 쓰는 중에도 다른 사람의 메시지가 보입니다.

## 메시지: Message, MessageType, MessageCodec

메시지는 종류(`type`), 보낸 사람(`sender`), 본문(`body`)으로 이루어집니다. 종류는 `JOIN`, `CHAT`, `LEAVE`, `SYSTEM`, `ERROR` 다섯 가지입니다.

`MessageCodec`은 메시지를 바이트로 바꿔 보내고, 받은 바이트를 다시 메시지로 되돌립니다.

보낼 때는 내용의 길이를 4바이트로 먼저 쓰고 내용을 씁니다. 읽을 때는 4바이트를 읽어 길이를 알아낸 다음, 그만큼 다 모일 때까지 읽습니다.

```text
보낸 것   [11][hello world]
받은 것   [11][hel  +  lo wo  +  rld]   → 11바이트가 모이면 처리
```

알아보기 쉽게 본문만 적은 그림입니다. 실제로는 종류와 보낸 사람도 같이 들어가서 더 깁니다.

길이가 64KB를 넘으면 잘못된 메시지로 보고 거절합니다. 이 제한이 없으면 엉뚱한 길이가 왔을 때 메모리를 그만큼 잡게 됩니다.

## 테스트: MessageCodecTest, ChatServerTest

`MessageCodecTest`는 네트워크 없이 세 가지를 확인합니다.

- 보낸 메시지가 그대로 돌아오는지
- 조금씩 나뉘어 도착해도 제대로 읽는지
- 너무 큰 메시지를 거절하는지

`ChatServerTest`는 서버를 실제로 켜고 여러 명이 접속해서 확인합니다.

- 한 사람이 보낸 글이 모두에게 가는지, 긴 글도 잘리지 않는지
- `/users`의 답이 물어본 사람에게만 가는지
- 나가거나 연결이 끊기면 남은 사람에게 알려 주는지
- 첫 메시지가 `JOIN`이 아니면 오류를 보내고 끊는지

포트 번호를 정해 두면 다른 프로그램이 쓰고 있을 때 테스트가 실패합니다. 그래서 포트를 0으로 열어 운영체제가 빈 포트를 고르게 하고, 받은 번호를 `port()`로 물어봅니다.
