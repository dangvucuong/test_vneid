# Hướng dẫn dùng SDK Android CA2 RS

Thư viện `sdk/ca2-sdk` (Kotlin, `minSdk 24`) gọi các API đăng ký và ký hash mà app React Native đang gọi. SDK giữ phiên, gọi mạng, băm PDF và ghép chữ ký. App chủ tự làm màn hình, máy ảnh, ô PIN và nhận token FCM.

Mã nguồn mẫu nằm ở `sdk/sample`. Phạm vi và các mục đã làm nằm ở `docs/PROGRESS_SDK_ANDROID.md`.

## Gắn vào app

Trong project Gradle của app chủ, trỏ tới module:

```kotlin
// settings.gradle.kts
include(":ca2-sdk")
project(":ca2-sdk").projectDir = file("../CA2-RS-main/sdk/ca2-sdk")
```

```kotlin
// app/build.gradle.kts
dependencies {
    implementation(project(":ca2-sdk"))
}
```

App chủ cần Java 17. File AAR phát hành nằm ở `sdk/ca2-sdk/build/outputs/aar/ca2-sdk-release.aar` sau lệnh `sdk\gradlew.bat :ca2-sdk:assembleRelease`. Khi nhúng file AAR bằng `files(...)`, khai báo thêm OkHttp `4.12.0` và BouncyCastle `bcpkix-jdk18on` `1.78.1`, vì phụ thuộc đó không đi theo file AAR.

Mọi app chủ thêm khối sau để tránh trùng file bên trong BouncyCastle:

```kotlin
android {
    packaging {
        resources {
            excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
    }
}
```

Quyền `INTERNET` đi theo manifest của SDK. Từ Android 13, app chủ tự khai báo và xin `POST_NOTIFICATIONS` trước khi ký, nếu muốn thấy thông báo «Ký CA2 RS thành công».

Mọi hàm gọi mạng đều chặn luồng gọi. Không gọi trên luồng giao diện. `sign` có thể chờ tới 3 phút. `submitPin` phải chạy trên luồng khác với luồng đang `sign`, nếu không PIN không được gửi trong lúc chờ.

## Cấu hình

`sp_id` và `sp_password` do app chủ truyền vào. Không ghi hai giá trị này trong SDK.

```kotlin
val http = Ca2HttpClient(
    Ca2Config(
        spId = spId,
        spPassword = spPassword,
    ),
)
```

URL mặc định là máy chủ đang dùng: đăng ký `apidkmobilesign.nacencomm.vn`, ký `apisign.nacencomm.vn`, hash `rmsca2.nacencomm.vn`, TSA `http://tsa.cavn.vn/get.aspx`. Có thể truyền URL khác khi thử. `toString()` của cấu hình che mật khẩu.

App chủ cho phép HTTP rõ đúng máy chủ TSA, và chặn HTTP ở các host còn lại:

```xml
<network-security-config>
    <base-config cleartextTrafficPermitted="false" />
    <domain-config cleartextTrafficPermitted="true">
        <domain includeSubdomains="false">tsa.cavn.vn</domain>
    </domain-config>
</network-security-config>
```

## Đăng ký

`RegistrationClient` đi theo thứ tự dưới. Quét CCCD và khuôn mặt vẫn do SDK `api.idcheck.vn` của app chủ. Lớp này chỉ nhận kết quả rồi gửi đi.

1. `listServicePackages(keyxt)` — `GetDSGoiDV_RS`. `keyxt` là khóa app chủ đưa vào, bắt buộc.
2. `submitProfile(profile)` — `DKMobilesign`. Mã dương trả về là `idcts`.
3. `uploadIdPhoto` hai lần, `IdPhotoSide.FRONT` (`capture1.png`) rồi `BACK` (`capture2.png`).
4. `submitMrz(deviceId, MrzScan(documentNumber, dateOfBirth, dateOfExpiry))`.
5. `submitEkyc`. `mrzJson`, `cardInfoJson` và `nfcJson` là JSON gốc từ máy quét. SDK bọc thêm một lần chuỗi trước khi gửi, giống app hiện tại.
6. `bindDevice(idcts, deviceId, fcmToken)` — `Ketnoithietbi_mobilesign`.
7. `confirmOtp`. OTP đến trong push có `key` bằng `0`, nội dung thông báo là mã. App so mã người dùng nhập với mã đó. SDK gọi `Kichhoatthietbi` và không gửi OTP lên query.
8. `setPin`. PIN ít nhất 6 ký tự.
9. `updatePushToken(deviceId, fcmToken)` — `CapnhatRegID`.

`resendOtp(fcmToken)` gửi lại OTP. Sau hồ sơ, `result()` trả `RegistrationResult(idcts, deviceId)`.

```kotlin
val registration = RegistrationClient(http)
val packages = registration.listServicePackages(keyxt)
val submitted = registration.submitProfile(
    RegistrationProfile(
        fullName = fullName,
        address = address,
        city = city,
        phone = phone,
        email = email,
        citizenId = citizenId,
        issuePlace = issuePlace,
        issueDate = issueDate,
        deviceName = Build.MODEL ?: "Android",
        deviceType = "Android",
        os = "Android",
        osVersion = Build.VERSION.RELEASE ?: "",
        deviceId = deviceId,
        employeeCode = employeeCode,
        packageCode = packages.first().code,
    ),
)
registration.uploadIdPhoto(citizenId, submitted.idcts, IdPhotoSide.FRONT, frontBytes, "image/png")
registration.uploadIdPhoto(citizenId, submitted.idcts, IdPhotoSide.BACK, backBytes, "image/png")
registration.submitMrz(deviceId, MrzScan(documentNumber, dateOfBirth, dateOfExpiry))
registration.submitEkyc(
    EkycSubmission(
        idcts = submitted.idcts,
        deviceId = deviceId,
        mrzJson = mrzJson,
        cardInfoJson = cardInfoJson,
        nfcJson = nfcJson,
        isValidIdCard = true,
        faceMatching = true,
        verifyId = true,
    ),
)
registration.bindDevice(submitted.idcts, deviceId, fcmToken)
registration.confirmOtp(enteredOtp, otpFromPush, submitted.idcts, deviceId, fcmToken)
registration.setPin(submitted.idcts, deviceId, pin)
val session = registration.updatePushToken(deviceId, fcmToken)
```

Mã lỗi đăng ký: `-1000` mã nhân viên, `-1001` CCCD đã gắn máy khác, `-1002` email hoặc điện thoại đã dùng. Kích hoạt máy dùng mã `0` và `-1` đến `-7`.

## Đăng nhập

PIN ở bước `setPin` là PIN đăng nhập. Lần mở app sau, `LoginClient` kiểm tra máy trước khi cho nhập PIN.

```kotlin
val login = LoginClient(http)
val device = login.checkDevice(deviceId)
val idcts = device.idcts ?: return // máy chưa kích hoạt, đưa về đăng ký
if (!login.hasPin(deviceId, idcts)) return // chưa có PIN, đưa về đặt PIN
val session = login.login(deviceId, pin)
```

`login` tự gọi lại `Kiemtrathietbi`, rồi `Dangnhap` với `idcts`, `device_id` và `pincode`. Cả ba API là `POST` body `{}`.

Cách đọc mã bám app hiện tại:

- `Kiemtrathietbi` trả số JSON lớn hơn `0` thì đó là `idcts`. Số `0`, số âm, hoặc chuỗi JSON nghĩa là máy chưa gắn.
- `Kiemtramapin` chỉ coi là đã có PIN khi trả đúng số `1`. Query dùng `DeviceID` và `idcts`.
- `Dangnhap` vào được khi số lớn hơn `1`. Số `1` không được tính là thành công. `-2` là sai PIN. App chủ tự đếm số lần nhập còn lại. `-4` và `-5` là tài khoản hoặc mã kích hoạt bị khóa.

Sau khi vào được, gửi lại token FCM bằng `registration.updatePushToken(deviceId, fcmToken)` hoặc `SignNotifier.setPushToken`.

## Ký một PDF trên máy

Dùng khi người dùng chọn file trên điện thoại. SDK chèn ô ký, băm ByteRange, gửi hash, hỏi trạng thái, lấy TSA rồi ghi PDF. TSA lỗi thì không trả file.

`userId` là CCCD hoặc mã số thuế đã đăng ký. `serialNumber` là serial chứng thư đã kích hoạt. `pageNumber` bắt đầu từ 1. `rect == null` dùng ô mặc định 184×54 tại (36, 36), rồi kẹp trong trang. `fontBytes` là file TTF, ví dụ Roboto. PDF dùng xref nén thì SDK từ chối với «PDF dùng xref nén. Hãy chọn file PDF thường.»

```kotlin
val signed = Ca2HashSigner(http).sign(
    pdf = pdfBytes,
    userId = citizenId,
    serialNumber = serial,
    pageNumber = 1,
    rect = SignRect(x, y, width, height),
    fontBytes = fontBytes,
    fallbackUserId = taxId,
    onStatus = { status -> /* cập nhật giao diện */ },
    notifier = notifier,
)
// signed.pdf là file đã ký, signed.transactionId là mã giao dịch
```

Hash gửi đi chưa gồm dấu thời gian. `sign_type` là `hash`, `time_stamp` và `urlWebhook` rỗng. Trạng thái được hỏi mỗi 3 giây, tối đa 3 phút.

## Push và thông báo khi đang ký file local

App chủ nhận FCM rồi đưa token và map `data` vào `SignNotifier`. SDK không gắn Firebase.

```kotlin
val notifier = SignNotifier(
    http,
    AndroidSignNotice(context),
    onPinRequired = { code -> /* hiện ô PIN */ },
    onSigned = { transactionId -> /* PDF đã ghi xong */ },
)
notifier.setPushToken(fcmToken, deviceId)
notifier.begin(deviceId, idcts)
```

Gọi `begin` trước `sign`. `sign` tự `end` khi xong hoặc khi lỗi. Trong `onMessageReceived`:

```kotlin
val handled = notifier.onPush(remoteMessage.data)
```

`handled == false` nghĩa là không có phiên ký, hoặc phiên này đã nhận một mã rồi. SDK bỏ qua, không hỏi PIN.

Khi người dùng nhập PIN:

```kotlin
notifier.submitPin(pin)
```

- Mã push khác `1`: `Ky_Mobilesign` dùng mã đó.
- Mã push bằng `1`: SDK lấy mã thật từ `Laydanhsachyeucauky_Mobilesign` rồi mới gọi `Ky_Mobilesign`.
- Kết quả `1`: `pinVerified` bật, `sign` tiếp tục hỏi `/api/data/status`. Sai PIN (`-3`) thì phiên vẫn mở, gọi lại `submitPin`. Hủy (`-4`) thì vòng hỏi dừng.
- PDF ghi xong: thông báo local đúng câu «Ký CA2 RS thành công» trên kênh `ca2_rs_sign`, rồi callback `onSigned`.

## Hash từ hệ thống khác

Khi hash không do máy tạo từ file local, chỉ xác nhận PIN. Không hỏi trạng thái và không ghép PDF.

```kotlin
val confirmed = ExternalHashConfirmation(http).confirm(
    code = pushCode,
    deviceId = deviceId,
    idcts = idcts,
    pin = pin,
)
// confirmed.message == "Xác thực thành công"
```

Quy tắc mã `1` giống phần trên. Kết quả `1` là hết việc, không chờ chữ ký trên máy.

## Lỗi

Bắt `Ca2Exception`:

| Lớp | Khi nào |
| --- | --- |
| `Network` | Không kết nối được |
| `Http` | HTTP không phải 2xx. Có `statusCode` và `responseBody` |
| `Business` | Máy chủ trả mã nghiệp vụ. Có `code` và `message` |

## Những gì SDK không làm

Các mục này cố ý nằm ngoài thư viện. App chủ không tìm thấy API tương ứng trong `com.rs.ca2.sdk`:

- Đổi PIN, từ chối ký, ký lô, hộp thư
- Quét CCCD, NFC và khuôn mặt (`api.idcheck.vn`)
- Edoc, SOAP, `ca2sp`, `apiuploadedoc`, `Guiyeucauky_Mobilesign`
- Ký cả file lên `signrsfileca2` (`SignFile`)
- VNeID và màn `KyFileVneId`
- Nhận FCM. App chủ tự tích hợp Firebase, rồi gọi `setPushToken` và `onPush`
