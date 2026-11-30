# SDK Android: đăng ký, ký hash, thông báo thành công

Thư viện Kotlin (AAR) để app Android native gọi cùng các API đăng ký và ký hash mà app React Native đang gọi. Danh sách API gốc nằm ở `docs/API_APP.md`. Cách gắn vào app chủ nằm ở `docs/HUONG_DAN_SDK_ANDROID.md`.

Phiên sau đọc file này và làm mục chưa tick đầu tiên trong phần Trạng thái. Xong mục nào thì tick mục đó.

## Trạng thái

- [x] sdk-khung: Tạo `sdk/ca2-sdk` (Kotlin, `minSdk 24`, xuất AAR) và `Ca2Config`, client HTTP, `Ca2Exception`
- [x] sdk-dangky: `RegistrationClient` gửi hồ sơ, ảnh, MRZ, eKYC, rồi gắn máy, OTP, đặt PIN, gửi token FCM
- [x] sdk-ky-hash: Lấy chứng thư, băm PDF trên máy, gửi hash, hỏi trạng thái, lấy TSA, ghi PDF
- [x] sdk-thong-bao: Nhận push khi đang ký, xác nhận PIN, hiện thông báo local khi ký xong
- [x] sdk-mau: App mẫu đăng ký, ký một PDF, và thấy thông báo thành công
- [x] sdk-doi-chieu: Cùng hồ sơ thử và cùng PDF, hash và mã `Ky_Mobilesign` trùng app React Native

## Phạm vi

SDK giữ phiên, gọi mạng, băm và ghép PDF, rồi trả kết quả. App chủ tự làm màn hình, máy ảnh, ô PIN và nhận token FCM.

| Phần | API | App chủ tự làm |
| --- | --- | --- |
| Đăng ký | `https://apidkmobilesign.nacencomm.vn/api/data/`: `GetDSGoiDV_RS`, `DKMobilesign`, `upload`, `InsMrzObject`, `EKYC_Object`. Sau hồ sơ, trên `https://apisign.nacencomm.vn/api/APISigncore/`: `Ketnoithietbi_mobilesign`, `Kichhoatthietbi`, `ResendOTP`, `thietlapmapin`, `CapnhatRegID` | Màn hình. Quét CCCD và khuôn mặt vẫn bằng SDK `https://api.idcheck.vn/`. SDK mới chỉ nhận kết quả rồi gửi đi |
| Đăng nhập | `Kiemtrathietbi`, `Kiemtramapin`, `Dangnhap`. PIN là PIN đã đặt lúc đăng ký | Màn hình và số lần nhập PIN còn lại |
| Ký hash | `https://rmsca2.nacencomm.vn`: `POST /rssp/v2/neac/get_certificate`, `POST /api/data/sign` với `sign_type = hash`, `POST /api/data/status`. TSA `http://tsa.cavn.vn/get.aspx` | Chọn file và vùng ký |
| Thông báo thành công | `CapnhatRegID`, `Laydanhsachyeucauky_Mobilesign`, `Ky_Mobilesign` | Đưa token FCM và sự kiện push vào SDK. SDK hiện thông báo local khi PDF đã ghi xong |

`APISigncore` là `POST`, header `Content-Type: application/json`, body rỗng `{}`. Tham số nằm trên query string. `Ky_Mobilesign` trả `1` khi PIN đúng, `0`, `-1` đến `-4` là lỗi.

`sp_id` và `sp_password` của CA2 RS do app chủ truyền vào `Ca2Config`. Không ghi hai giá trị này vào mã nguồn SDK hay file này.

## Ngoài phạm vi

Không gọi và không gói các phần sau vào SDK:

- `https://ca2sp.nacencomm.vn` và mọi API file đi cùng host này trên `https://apiuploadedoc.nacencomm.vn` (`GetFolder`, `Upload`, `GetFile`, `VerifySignature`, `HashPDFFile`, `GhepCKY`, `Pheduyet_Kydientu`)
- SOAP `https://apiedoc.nacencomm.vn/apiEdoc.asmx` và `https://apiedoc.nacencomm.vn/apiThietlaptemplate.asmx`
- `Guiyeucauky_Mobilesign`
- Ký cả file trên `https://signrsfileca2.nacencomm.vn/api/data/SignFile`
- VNeID: `gatewayvneid.nacencomm.vn`, `loginvneid.nacencomm.vn`, màn `KyFileVneId`
- Hộp thư ký: danh sách đã ký, từ chối, ký lô, `LayDSPush`, đổi PIN, passkey, `ca2rs.nacencomm.vn`
- Sửa hành vi app React Native hiện tại. App đó chỉ là nguồn để đối chiếu

## Hợp đồng ký hash

Bám `utils/ca2RsClient.js`, `utils/pdfVneId.js` và `screen/openpdf.tsx` (`handleSaveCa2`, `submitNotifyPin`).

1. `get_certificate` theo `user_id` và serial. Body có `sp_id`, `sp_password`, `user_id`.
2. Chèn vùng ký và băm PDF trên máy. Hash gửi sang rmsca2 chưa gồm token TSA.
3. `POST /api/data/sign`: `sign_files[].data_to_be_signed` là hash, `sign_type` là `hash`, `time_stamp` rỗng, `urlWebhook` rỗng.
4. Hỏi `POST /api/data/status` mỗi 3 giây, tối đa 3 phút, cho đến khi có `signature_value`.
5. `POST http://tsa.cavn.vn/get.aspx`, `Content-Type: application/timestamp-query`. Imprint là SHA-256 của byte chữ ký, theo RFC 3161. Token gắn vào PKCS#7 bằng thuộc tính không ký `1.2.840.113549.1.9.16.2.14`. TSA lỗi thì không ghi PDF.
6. App chủ cho phép HTTP rõ tới đúng `tsa.cavn.vn`.

Trong lúc `signAndWait` đang chạy, FCM có `data.code` thì SDK hỏi PIN:

- `code` khác `1`: gọi `Ky_Mobilesign` với `Code`, `device_id`, `IDCTS`, `pincode`.
- `code` bằng `1`: lấy mã thật từ `Laydanhsachyeucauky_Mobilesign` rồi mới gọi `Ky_Mobilesign`.
- Kết quả `1`: tiếp tục chờ chữ ký. `-3` sai PIN, `-2` mã không hợp lệ, `-4` hủy yêu cầu.
- Push đến khi không có phiên ký thì SDK bỏ qua.

Khi PDF đã ghi, SDK trả `transactionId` và hiện thông báo local "Ký CA2 RS thành công".

## Việc từng mục

**sdk-khung.** Gradle độc lập trong `sdk/`, không gắn vào module `android/app` của React Native. OkHttp. `Ca2Config` chứa base URL và thông tin CA2 RS để đổi máy chủ khi thử. `Ca2Exception` gom lỗi mạng, HTTP và mã nghiệp vụ.

**sdk-dangky.** `RegistrationClient` theo thứ tự: gói dịch vụ, `DKMobilesign`, ảnh, MRZ, eKYC, gắn máy, OTP, đặt PIN, `CapnhatRegID`. Trả `idcts` và `deviceId`.

**sdk-ky-hash.** Chuyển lấy chứng thư, chuẩn bị PDF, băm, gửi hash, hỏi trạng thái, TSA và ghép chữ ký sang Kotlin. Vùng chữ ký giữ kích thước đang dùng trong `pdfVneId.js`.

**sdk-thong-bao.** `SignNotifier` nhận token FCM và sự kiện push từ app chủ. Chỉ xử lý push khi đang có phiên ký hash. Xong thì callback cộng thông báo local.

**sdk-mau.** Ba việc trên một app Android nhỏ: đăng ký, ký một PDF, đang mở app khi thông báo thành công hiện.

**sdk-doi-chieu.** Một hồ sơ thử và một PDF thử. Hash gửi rmsca2 và mã xác nhận `Ky_Mobilesign` trùng một lần ký từ app React Native.
