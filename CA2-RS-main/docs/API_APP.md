# API mà ứng dụng CA2 Remote Signing gọi

Tài liệu này liệt kê các API mạng mà app đang gọi trong mã nguồn `CA2-RS-main`. Không gồm link mở trình duyệt, ảnh tĩnh, hay mã test.

Quy ước của nhóm `APISigncore`: hầu hết là `POST`, header `Content-Type: application/json`, body rỗng `{}`. Tham số nằm trên query string.

## 1. Máy chủ ký và tài khoản: `https://apisign.nacencomm.vn/api/APISigncore/`

| API | Tham số chính | Việc app dùng |
| --- | --- | --- |
| `Kiemtrathietbi` | `device_id` | Kiểm tra máy đã gắn với mã kích hoạt chưa. Gọi khi mở app, đăng nhập, đổi PIN. |
| `Kiemtramapin` | `DeviceID` | Kiểm tra tài khoản đã đặt PIN chưa, sau khi máy đã được kích hoạt. |
| `Dangnhap` | `idcts`, `pincode`, `device_id` | Đăng nhập bằng mã kích hoạt và PIN. |
| `CapnhatRegID` | `device_id`, `regid` | Gửi token thông báo đẩy (FCM) của máy lên server. |
| `Ketnoithietbi_mobilesign` | `idcts`, `regid`, `devid` | Gắn mã kích hoạt với máy và token thông báo. |
| `Kichhoatthietbi` | `idcts`, `otp`, `regid`, `devid` | Xác nhận OTP để hoàn tất kích hoạt. |
| `ResendOTP` | `regid` | Gửi lại OTP kích hoạt. |
| `thietlapmapin` | `idcts`, `pincode` | Đặt PIN lần đầu. |
| `Doimapin` | `pincode_new`, `pincode_old`, `idcts`, `device_id` | Đổi PIN. |
| `LaythongtinCTS_DeviceID_HSDT` | `device_id` | Lấy thông tin chứng thư theo máy. |
| `LaythongtinCTS_DeviceID_HSDT2025` | `device_id` | Bản mới của API chứng thư, dùng trong `utils/apiService.js`. |
| `Laycert_Serial` | `serial` | Lấy chứng thư theo serial khi xem chi tiết tài liệu. |
| `Laydanhsachyeucauky_Mobilesign` | `deviceid`, `idcts` | Danh sách yêu cầu ký đang chờ. |
| `Laydanhsachyeucaudaky_Mobilesign` | `deviceid`, `idcts` | Danh sách yêu cầu đã ký. |
| `LayDSChuky_2024` | `code` | Danh sách chữ ký của một yêu cầu. |
| `LayDSPush` | `deviceid` | Danh sách thông báo. |
| `Ky_Mobilesign` | `Code`, `device_id`, `IDCTS`, `pincode` | Ký một yêu cầu. Kết quả thường là `1` thành công, `0`, `-1` đến `-4` là các lỗi PIN, hết hạn hoặc từ chối. |
| `Tuchoiky_mobilesign` | `Code`, `device_id`, `IDCTS`, `pincode` | Từ chối một yêu cầu ký. |
| `Kyarr_Mobilesign_Object` | body JSON, không để rỗng | Ký nhiều yêu cầu. Mỗi phần tử có `Code`, `device_id`, `IDCTS`, `pincode`. |
| `Tuchoikylo` | body JSON | Từ chối ký theo lô. |
| `Guiyeucauky_Mobilesign` | body JSON | Edoc tạo yêu cầu ký mobilesign sau khi đã băm PDF trên server. |

## 2. Đăng ký chứng thư: `https://apidkmobilesign.nacencomm.vn/api/data/`

| API | Phương thức | Dữ liệu | Việc app dùng |
| --- | --- | --- | --- |
| `DKMobilesign` | POST JSON | Thông tin người đăng ký, mã gói dịch vụ | Gửi hồ sơ đăng ký mobilesign. |
| `EKYC_Object` | POST JSON | `IDCTS`, `DeviceID`, MRZ, thông tin thẻ, kết quả NFC và khuôn mặt | Gửi kết quả eKYC sau khi đăng ký. |
| `upload` | POST multipart, field `photo` | Query `mst`, `idcts`, `filename` | Tải ảnh giấy tờ khi đăng ký. |
| `InsMrzObject` | POST | Query `DeviceID` | Gửi dữ liệu MRZ sau khi quét CCCD. |
| `GetDSGoiDV_RS` | GET | Query `keyxt` | Lấy danh sách gói dịch vụ. |

## 3. CA2 RS ký hash trên máy: `https://rmsca2.nacencomm.vn`

App tự băm PDF, chỉ gửi hash đi và nhận chữ ký về. Body luôn có `sp_id`, `sp_password`, `user_id`.

| API | Dữ liệu chính | Việc app dùng |
| --- | --- | --- |
| `POST /rssp/v2/neac/get_certificate` | `serial_number` | Lấy chứng thư và chuỗi chứng thư của tài khoản. |
| `POST /api/data/sign` | `sign_files[].data_to_be_signed` là hash, `sign_type` = `hash`, `serial_number`, `transaction_id` | Gửi hash để ký. `time_stamp` đang gửi rỗng. |
| `POST /api/data/status` | `transaction_id` | Hỏi lại cho đến khi có `signature_value` hoặc hết 3 phút. |

Sau khi có chữ ký, app tự gọi TSA, không gửi thêm bước này sang rmsca2.

## 4. Dấu thời gian: `http://tsa.cavn.vn/get.aspx`

| Phương thức | Nội dung | Việc app dùng |
| --- | --- | --- |
| POST | `Content-Type: application/timestamp-query`. Body là RFC 3161, imprint là SHA-256 của byte chữ ký | Chỉ dùng khi ký CA2 local. Token trả về được gắn vào PKCS#7. Nếu lỗi, app không ghi PDF. |

## 5. Ký file trên server: `https://signrsfileca2.nacencomm.vn`

| API | Phương thức | Dữ liệu | Việc app dùng |
| --- | --- | --- | --- |
| `/api/data/SignFile` | POST multipart, field `resource` | Query `idcts`, `toadoky` (`x y rộng cao trang`) | Đưa cả file PDF lên server để ký theo vùng đã chọn. |

## 6. Edoc, file và SOAP

### File: `https://apiuploadedoc.nacencomm.vn`

| API | Phương thức | Dữ liệu | Việc app dùng |
| --- | --- | --- | --- |
| `/api/data/GetFolder` | POST | Query `taikhoan` | Danh sách thư mục của email. |
| `/api/data/Upload` | POST multipart, field `file` | Query `taikhoan`, `thumucluu` | Tải PDF lên. Có một chỗ upload ảnh chữ ký đang gắn sẵn tài khoản `dangvucuong`, thư mục `anhuploadturs`. |
| `/api/data/GetFile` | GET | Query `sourcefile` | Tải PDF về máy để xem. |
| `/api/data/VerifySignature` | POST | Query `sourcefile` | Kiểm tra chữ ký trên file. |
| `/api/data/HashPDFFile` | POST | `idfile`, `taikhoanky`, `serial`, `sourcepath`, trang và tọa độ vùng ký | Server băm PDF edoc. |
| `/api/data/GhepCKY` | POST | `rescode`, `tempfile`, `serial`, `sourefile`, `signaturefield` | Server ghép chữ ký vào PDF edoc. |
| `/api/data/Pheduyet_Kydientu` | POST multipart, field `file` | PDF, mã tài liệu, tài khoản ký, tọa độ | Phê duyệt bằng ảnh chữ ký. |

File đã lưu còn được mở qua `https://ca2sp.nacencomm.vn/` cộng đường dẫn file.

### SOAP văn bản: `https://apiedoc.nacencomm.vn/apiEdoc.asmx`

Mọi lời gọi là `POST`, `Content-Type: application/soap+xml`, namespace `http://tempuri.org/`.

| Action | Dữ liệu chính | Việc app dùng |
| --- | --- | --- |
| `Laythongtintaikhoan` | `Email` | Phiên edoc sau khi đã đăng nhập CA2. |
| `Laythietlapphuongthuckysomacdinh` | email tài khoản | Phương thức ký mặc định. |
| `LayDSVB_Choky` | `Email` | Văn bản chờ ký. |
| `LayDSVBNhan` | `Email` | Văn bản đã nhận. |
| `LayDSVBDatao` | `Email` | Văn bản đã tạo. |
| `LayDSVB` | `Email`, `tieuchi` (`0` tất cả, `4` từ chối, `6` thùng rác) | Các danh sách còn lại. |
| `GetDMTailieu` | `idtaikhoan` | Danh mục tài liệu. |
| `LayTTVB` | `idFile` | Chi tiết văn bản và người ký. |
| `LaylogVB` | `idFile` | Nhật ký văn bản. |
| `TaoVB` | tên file, vị trí lưu, người tạo, phân loại, thư mục | Tạo văn bản sau khi upload. |
| `GanDMTailieu` | người tạo, mã danh mục, `idFile` | Gán danh mục. |
| `Thietlaptaikhoanky` | `idFile`, email người ký, trình tự, hình thức | Gán người ký. |
| `Thietlapvungky` | `idFile`, người ký, trang, thông tin vùng ký | Lưu vùng ký. |
| `GuiVB` | `idFile`, tài khoản thực hiện | Gửi văn bản cho người ký. |
| `KyVB` | `idFile`, tài khoản ký, phương thức, trình tự | Đánh dấu đã ký. |
| `TuchoiVB` | `idFile`, người thực hiện, lý do | Từ chối văn bản. |
| `XoaVB` | thông tin văn bản cần xóa | Đưa vào thùng rác. |
| `UndoXoaVB` | thông tin văn bản | Khôi phục khỏi thùng rác. |
| `Laythongtinthietlapky_hash` | tài khoản và văn bản | Lấy thông tin trước khi băm PDF. |
| `LayDSDanhba` | `Email` | Danh bạ. |
| `Themmoidanhba` | tài khoản tạo và thông tin liên hệ | Thêm danh bạ. |
| `Suadanhba` | `idDanhba` và thông tin liên hệ | Sửa danh bạ. |
| `Xoadanhba` | `idDanhba` | Xóa danh bạ. |
| `ThemmoiDMTailieu` | `idtaikhoan`, tên, ghi chú | Thêm danh mục. |
| `SuaDMTailieu` | `MaDM`, tên, ghi chú | Sửa danh mục. |
| `XoaDMTailieu` | `MaDM` | Xóa danh mục. |
| `Capnhatthongtintaikhoan` | email, họ tên, điện thoại, MST, tổ chức, CCCD | Sửa hồ sơ edoc. |
| `Thietlapphuongthuckymobilesign_IDCTS` | tài khoản, `idcts`, `macdinh` | Đặt mobilesign làm cách ký mặc định. |
| `SendMail` | email nhận, tiêu đề, nội dung | Gửi thư chia sẻ tài liệu. |

### SOAP mẫu ký: `https://apiedoc.nacencomm.vn/apiThietlaptemplate.asmx`

| Action | Việc app dùng |
| --- | --- |
| `dstemplate_thietlap` | Danh sách mẫu vùng ký. |
| `Luuthietlap_template` | Tạo mẫu. Trường `template` gửi dạng CDATA. |
| `Capnhatthietlap_template` | Sửa mẫu. |
| `Xoathietlap_template` | Xóa mẫu. |

## 7. VNeID: `https://gatewayvneid.nacencomm.vn`

| API | Phương thức | Việc app dùng |
| --- | --- | --- |
| `/api/vneid/providers` | GET | Danh sách nhà cung cấp khi đăng ký chứng thư trong edoc. |
| `/api/vneid/certificates/register` | POST JSON | Đăng ký chứng thư VNeID. Body có `userInfo`, `provider`, `servicePackCode`, `originatorCode`. |
| `/api/vneid/certificates/status/{transactionCode}` | GET | Hỏi trạng thái đăng ký. Header `X-Request-Id` nếu server trả `requestId`. |
| `/api/vneid/certificates/list/{citizenPid}` | GET | Danh sách chứng thư theo CCCD trước khi ký. |
| `/api/vneid/signings/hash` | POST JSON | Gửi hash PDF. Body có `credentialID`, `originatorCode` = `CA2_MobileSign`, `documents[].digestValue`. |
| `/api/vneid/signings/polling/{handle}` | GET | Hỏi kết quả ký trên VNeID khoảng 3 giây một lần. |

Màn `KyFileVneId` dùng cùng nhóm API ký hash và polling. Màn này không nối vào văn bản edoc.

## 8. Chia sẻ sinh trắc VNeID: `https://loginvneid.nacencomm.vn`

| API | Phương thức | Body | Việc app dùng |
| --- | --- | --- | --- |
| `/biometric-share-info/init` | POST JSON | `{ cccd }` | Tạo giao dịch chia sẻ. App mở `https://webvneid2.teca.vn/share/{txnId}`. |
| `/biometric-share-info/get-transaction` | POST JSON | `{ tnx }` | Lấy kết quả khi app được mở lại bằng đường dẫn `/callback/vneid/`. |

## 9. Tài khoản CA2 RS

| API | Việc app dùng |
| --- | --- |
| `GET https://ca2rs.nacencomm.vn/user/list-user-from-mbk?mabutky={idcts}` | Danh sách user gắn với mã bút ký, màn hình chính. |
| `GET https://ca2rs.nacencomm.vn/domains` | Danh sách domain khi đăng ký passkey. |
| `GET https://api.nacecomm.online/user/list-user-from-mbk?mabutky={idcts}` | Cùng chức năng danh sách user, nhưng màn quản lý đăng nhập đang gọi host khác, tên miền viết `nacecomm`. |

## 10. SDK eKYC trên Android

App không tự ghép từng URL của nhà cung cấp. Native khởi tạo SDK bằng `API_BASE_URL` và `API_BIO2345_BASE_URL`, cả hai đang là `https://api.idcheck.vn/`. SDK tự gọi máy chủ này khi quét CCCD, so khớp khuôn mặt và xác thực BIO 2345.

## Việc không phải API nghiệp vụ

- `https://applink.nacencomm.vn` là link mở app và trang kích hoạt, app không gọi API ở host này.
- Token FCM lấy từ Firebase rồi gửi đi bằng `CapnhatRegID`.
- Ảnh mặc định trên Google Drive và ảnh mẫu chỉ để hiển thị, không phải API nghiệp vụ.
