# PFHAE Protokol v1

Tüm mesajlar **JSON** metni olarak WebSocket (WS) üzerinden iletilir.
Ağ sürümü: `1`. Sürüm uyuşmazlığında bağlantı reddedilir (`handshake_denied`).

## Ortak alanlar

| Alan  | Tür    | Açıklama                                   |
|-------|--------|--------------------------------------------|
| type  | string | Mesaj tipi                                 |
| ver   | int    | Protokol sürümü (1)                        |
| from  | string | Gönderen rol: `agent` / `panel` / `server` |
| to    | string | Hedef rol/oturum id (isteğe bağlı)         |
| ts    | int    | Zaman damgası (ms)                         |

## Topoloji

```
[panel (App1)]  <->  [server WS relay]  <->  [agent (App2)]
```

Sunucu, `panel` ve `agent` oturumlarını eşleştirir ve aradaki mesajları iletir.
Sunucu birden çok agent'ı tutar (`sessions` anahtarı = handshake `id`); röle
mesajın `to` alanına göre hedeflenir (`to` bir oturum id'si ise o oturuma gider;
değilse tek `agent` varsayılanı kullanılır).

## Mesajlar

### handshake — istemci → sunucu
```json
{"type":"handshake","ver":1,"from":"agent","role":"agent",
 "id":"T1"}
```
Token **yalnızca panel** için zorunludur (agent'lar token'sız bağlanır):
```json
{"type":"handshake","ver":1,"from":"panel","role":"panel",
 "id":"P1","token":"<şifreli token>"}
```
Sunucu panel token'ini ve protokol sürümünü doğrular → `handshake_ok` ya da `handshake_denied`.

### handshake_ok — sunucu → istemci
```
{"type":"handshake_ok","ver":1,"from":"server","to":"agent","id":"T1"}
```

### handshake_denied — sunucu → istemci
```
{"type":"handshake_denied"}
```
Token eksik/hatalı (panel) veya sürüm uyuşmazlığında döner. Agent kendini imha etmez.

### agent_list — sunucu → panel (bağlı agent'lar)
```
{"type":"agent_list","ver":1,"from":"server","to":"panel","agents":["T1","T2"]}
```
Bir agent bağlandığında/koptuğunda ve panel `list_agents` istediğinde gönderilir.
`agents` dizisi bağlı tüm agent id'lerini içerir.

### list_agents — panel → sunucu (listeyi yenile)
```
{"type":"list_agents","ver":1,"from":"panel","to":"server"}
```
Sunucu güncel `agent_list` gönderir.

### notify — sunucu → client (bilgilendirme)
```
{"type":"notify","ver":1,"from":"server","to":"agent","level":"info","message":"Agent bağlandı"}
```

### approval_request — panel → agent (şifreli erişim isteği)
```
{"type":"approval_request","ver":1,"from":"panel","to":"agent",
 "reason":"test oturumu","password":"<erişim şifresi>"}
```
Agent GUI'sizdir; kullanıcı onayı yoktur. Şifre **panel tarafından girilir** ve
agent bunu `agent.json` içindeki `"pass"` değeriyle karşılaştırır.

### approval_response — agent → panel, onay sonucu
```
{"type":"approval_response","ver":1,"from":"agent","to":"panel","approved":true,"ts":...}
```
`approved=true` yalnızca gönderilen şifre agent'ın yapılandırılmış `"pass"` değeriyle
eşleşirse gönderilir. `approved=false` ise kontrol yetkisi açılmaz.

### control_handoff — server → panel, kontrol devri (onay sonrası)
```
{"type":"control_handoff","ver":1,"from":"server","to":"panel","id":"T1","session":"s1"}
```

## Faz 2 mesajları (konsol + dosya)

Yalnızca agent onay verdikten sonra (`approval_response approved=true`) işlenir.
Agent, onaysız gelen komut/dosya isteklerini `ok=false` ile yanıtlar; yetki açılmaz.

### cmd — panel → agent (konsol komutu)
```
{"type":"cmd","ver":1,"from":"panel","to":"agent","cmd":"dir"}
```
Agent, onay varsa `cmd.exe /c <cmd>` çalıştırır (15sn zaman aşımı) ve yanıt döner:
```
{"type":"cmd_result","ver":1,"from":"agent","to":"panel","ok":true,"cmd":"dir","exit":0,"output":"<çıktı>"}
```

### file_put — panel → agent (dosya gönder)
```
{"type":"file_put","ver":1,"from":"panel","to":"agent","name":"rapor.txt","data":"<base64>"}
```
Agent dosyayı sandbox'ına yazar, `file_ack` döner:
```
{"type":"file_ack","ver":1,"from":"agent","to":"panel","ok":true,"name":"rapor.txt","size":123}
```

### file_get — panel → agent (dosya al)
```
{"type":"file_get","ver":1,"from":"panel","to":"agent","name":"rapor.txt"}
```
Agent onay varsa sandbox'tan okur ve `file_data` ile döner (sınır 20MB):
```
{"type":"file_data","ver":1,"from":"agent","to":"panel","ok":true,"name":"rapor.txt","size":123,"data":"<base64>"}
```

## Faz 3 mesajları (fare/klavye + ekran)

Yalnızca onay (control) sonrası işlenir; aksi hâlde agent `input_ack ok=false` döner.

### screen_get / screen_data
```
{"type":"screen_get","ver":1,"from":"panel","to":"agent"}
```
Agent ekranı JPEG olarak çeker (genişlik ≤1280) ve döner:
```
{"type":"screen_data","ver":1,"from":"agent","to":"panel","ok":true,"sw":1920,"sh":1080,"data":"<base64>"}
```

### mouse_move / mouse_click / mouse_wheel
```
{"type":"mouse_move","ver":1,"from":"panel","to":"agent","x":120,"y":340}
{"type":"mouse_click","ver":1,"from":"panel","to":"agent","button":"left|right|middle","double":false}
{"type":"mouse_wheel","ver":1,"from":"panel","to":"agent","amount":-3}
```

### key_type / key_press
```
{"type":"key_type","ver":1,"from":"panel","to":"agent","text":"merhaba"}
{"type":"key_press","ver":1,"from":"panel","to":"agent","key":"ENTER"}   // ENTER,TAB,F5,CTRL,WIN,...
```
Agent her komut için onay alanı (`input_ack ok=true|false, action, detail`) döner.

## Güvenlik notu
- Agent'ın dosya işlemleri yalnızca kendi **sandbox** klasörü içinde çalışır; yol aşımı (path traversal) engellenir.
- Konsol komutları ve dosya alışverişi yalnızca **onay** ile çalışır; onay olmadan tümü kapalıdır.
- "Geçici cache" (server/cache) büyük dosya aktarımında kullanılmak üzere ayrılmıştır.

Bu protokol Faz 1-3'ü (handshake, notify, onay, konsol, dosya, fare/klavye, ekran) kapsar.