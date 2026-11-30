const fs = require("fs");
const path = require("path");
const forge = require("node-forge");
const pdfVneId = require("../../../../../utils/pdfVneId");

const repo = path.resolve(__dirname, "../../../../..");
const signingTime = new Date(1700000000000);

function registrationBody() {
  const personalInfo = {
    hoVaTen: "Nguyễn Văn A",
    diaChi: "1 Lê Lợi",
    tinhTP: "Hà Nội",
    maSoCaNhan: "001090000001",
    noiCap: "Cục Cảnh sát",
    ngayCap: "01/01/2020",
  };
  const deviceInfo = {
    deviceName: "Pixel",
    deviceType: "Android",
    os: "Android",
    version: "14",
    uuid: "device-1",
  };
  const contact = { email: "a@example.com", phone: "0900000000", businessCode: "NV01" };
  const employeeCode = (contact.businessCode || "").trim();
  return JSON.stringify({
    HoTen: personalInfo.hoVaTen,
    DiaChi: personalInfo.diaChi,
    ThanhPho: personalInfo.tinhTP,
    DienThoai: contact.phone,
    Email: contact.email,
    CCCD: personalInfo.maSoCaNhan,
    Noicap: personalInfo.noiCap,
    Ngaycap: personalInfo.ngayCap,
    tenmay: deviceInfo.deviceName,
    loaimay: deviceInfo.deviceType,
    hedieuhanh: deviceInfo.os,
    phienban: deviceInfo.version,
    soseri: deviceInfo.uuid,
    TKKinhdoanh: employeeCode,
    makd: "",
    MaGoiDV: "CA2RSCNFREE",
    contractNo: "",
  });
}

function classicPdf() {
  const objects = [
    "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n",
    "2 0 obj\n<< /Type /Pages /Count 1 /Kids [3 0 R] >>\nendobj\n",
    "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 400] >>\nendobj\n",
  ];
  let body = "%PDF-1.4\n";
  const offsets = [];
  objects.forEach((obj) => {
    offsets.push(body.length);
    body += obj;
  });
  const xrefAt = body.length;
  body += `xref\n0 ${objects.length + 1}\n`;
  body += "0000000000 65535 f \n";
  offsets.forEach((offset) => {
    body += `${String(offset).padStart(10, "0")} 00000 n \n`;
  });
  body += `trailer\n<< /Size ${objects.length + 1} /Root 1 0 R >>\n`;
  body += `startxref\n${xrefAt}\n%%EOF\n`;
  return Buffer.from(body, "latin1");
}

function certificate() {
  const keys = forge.pki.rsa.generateKeyPair(2048);
  const cert = forge.pki.createCertificate();
  cert.publicKey = keys.publicKey;
  cert.serialNumber = "01";
  cert.validity.notBefore = new Date(signingTime.getTime() - 60000);
  cert.validity.notAfter = new Date(signingTime.getTime() + 86400000);
  const attrs = [{ name: "commonName", value: "Nguyen Van A" }];
  cert.setSubject(attrs);
  cert.setIssuer(attrs);
  cert.sign(keys.privateKey, forge.md.sha256.create());
  return forge.util.encode64(forge.asn1.toDer(forge.pki.certificateToAsn1(cert)).getBytes());
}

function kyQuery(code) {
  const deviceId = "device-1";
  const idcts = "15";
  const pin = "123456";
  return `Code=${code}&device_id=${deviceId}&IDCTS=${idcts}&pincode=${pin}`;
}

async function main() {
  const font = fs.readFileSync(path.join(repo, "assets/fonts/Roboto-Regular.ttf"));
  const prepared = await pdfVneId.prepareSignedPdf(classicPdf(), {
    pageNumber: 1,
    rect: { x: 36, y: 36, width: 184, height: 54 },
    reason: "CA2 Sign",
    signerName: "Nguyễn Văn A",
    signingTime,
    fontBytes: font,
  });
  const material = pdfVneId.digestForVneId(prepared, [certificate()], signingTime);
  const outDir = path.resolve(__dirname, "../../../build/doi-chieu");
  fs.mkdirSync(outDir, { recursive: true });
  const preparedPdf = path.join(outDir, "prepared.pdf");
  fs.writeFileSync(preparedPdf, Buffer.from(prepared.pdf, "latin1"));
  process.stdout.write(JSON.stringify({
    registrationBody: registrationBody(),
    digestValue: material.digestValue,
    byteRange: prepared.byteRange,
    preparedPdf: preparedPdf.replace(/\\/g, "/"),
    signingTime: signingTime.getTime(),
    directCodeQuery: kyQuery("KY-77"),
    resolvedCodeQuery: kyQuery("KY-77"),
  }));
}

main().catch((error) => {
  process.stderr.write(String(error && error.stack ? error.stack : error));
  process.exit(1);
});
