"""Builds ios/Sinatura/Sinatura/Resources/Localizable.xcstrings from the Android strings
(values, values-es, values-gl) plus the iOS-only strings below. Run from the repo root."""
import json, re, subprocess, xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
RES = ROOT / "android/src/main/res"
LANGS = {"en": "values", "es": "values-es", "gl": "values-gl"}

IOS = {
    "about_licenses_ios": ("Sinatura is built only on Apple frameworks and its own open-source PDF and signature code.",
                           "Sinatura usa solo frameworks de Apple y su propio código abierto para PDF y firmas.",
                           "Sinatura usa só frameworks de Apple e o seu propio código aberto para PDF e sinaturas."),
    "cancel": ("Cancel", "Cancelar", "Cancelar"),
    "cert_hint_ios": ("Import your .p12 or .pfx certificate to sign", "Importa tu certificado .p12 o .pfx para firmar",
                      "Importa o teu certificado .p12 ou .pfx para asinar"),
    "cert_password_footer": ("The certificate and its private key are stored in this app's keychain on this device only.",
                             "El certificado y su clave privada se guardan solo en el llavero de esta app en este dispositivo.",
                             "O certificado e a súa clave privada gárdanse só no chaveiro desta app neste dispositivo."),
    "cert_password_prompt_fmt": ("Password for %1$@", "Contraseña de %1$@", "Contrasinal de %1$@"),
    "certificates": ("Certificates", "Certificados", "Certificados"),
    "certificates_footer": ("Swipe left on a certificate to delete it from this device.",
                            "Desliza un certificado a la izquierda para borrarlo de este dispositivo.",
                            "Esvara un certificado á esquerda para borralo deste dispositivo."),
    "delete": ("Delete", "Eliminar", "Eliminar"),
    "delete_certificate_body_fmt": ("“%1$@” and its private key will be removed from this device.",
                                    "Se eliminarán “%1$@” y su clave privada de este dispositivo.",
                                    "Eliminaranse “%1$@” e a súa clave privada deste dispositivo."),
    "delete_certificate_title": ("Delete certificate?", "¿Eliminar el certificado?", "Eliminar o certificado?"),
    "done": ("Done", "Hecho", "Feito"),
    "error_title": ("Something went wrong", "Algo salió mal", "Algo saíu mal"),
    "feature_keys_body_ios": ("Import your .p12 certificate once. It stays in this app's keychain and never leaves the device.",
                              "Importa tu certificado .p12 una vez. Se queda en el llavero de la app y nunca sale del dispositivo.",
                              "Importa o teu certificado .p12 unha vez. Queda no chaveiro da app e nunca sae do dispositivo."),
    "import": ("Import", "Importar", "Importar"),
    "import_certificate_title": ("Import certificate", "Importar certificado", "Importar certificado"),
    "imported_fmt": ("Imported %1$@", "Importado: %1$@", "Importado: %1$@"),
    "keychain_error_fmt": ("Keychain error %1$ld", "Error del llavero %1$ld", "Erro do chaveiro %1$ld"),
    "no_certificates_body": ("Import a .p12 or .pfx file with your certificate and private key, for example from Files or an email attachment.",
                             "Importa un archivo .p12 o .pfx con tu certificado y clave privada, por ejemplo desde Archivos o un adjunto de correo.",
                             "Importa un ficheiro .p12 ou .pfx co teu certificado e clave privada, por exemplo desde Arquivos ou un anexo de correo."),
    "no_certificates_title": ("No certificates yet", "Aún no hay certificados", "Aínda non hai certificados"),
    "no_identity_in_file": ("The file has no certificate with a private key.", "El archivo no contiene un certificado con clave privada.",
                            "O ficheiro non contén un certificado con clave privada."),
    "overwrite_confirm_body": ("The original file will be replaced by the signed version.",
                               "El archivo original se sustituirá por la versión firmada.",
                               "O ficheiro orixinal substituirase pola versión asinada."),
    "overwrite_confirm_title": ("Overwrite the original?", "¿Sobrescribir el original?", "Sobrescribir o orixinal?"),
    "password": ("Password", "Contraseña", "Contrasinal"),
    "read_only_hint_ios": ("This PDF can’t be overwritten from here. Save a copy or share it.",
                           "Este PDF no se puede sobrescribir desde aquí. Guarda una copia o compártelo.",
                           "Este PDF non se pode sobrescribir desde aquí. Garda unha copia ou compárteo."),
    "resize_handle": ("Resize signature", "Cambiar tamaño de la firma", "Cambiar o tamaño da sinatura"),
    "signature_box": ("Signature position", "Posición de la firma", "Posición da sinatura"),
    "unsupported_key": ("Only RSA and EC keys are supported.", "Solo se admiten claves RSA y EC.", "Só se admiten claves RSA e EC."),
    "view_signatures": ("View signatures", "Ver firmas", "Ver sinaturas"),
    "wrong_password": ("Wrong password.", "Contraseña incorrecta.", "Contrasinal incorrecto."),
}


def android(lang):
    out = {}
    for e in ET.parse(RES / LANGS[lang] / "strings.xml").getroot():
        if e.tag == "string" and e.text is not None:
            t = e.text.replace("\\'", "'").replace('\\"', '"').replace("\\n", "\n")
            t = re.sub(r"%(\d)\$s", r"%\1$@", t)
            t = re.sub(r"%(\d)\$d", r"%\1$ld", t)
            out[e.get("name")] = t
    return out


def main():
    swift = ROOT / "ios/Sinatura/Sinatura"
    used = set(re.findall(r'"([a-z][a-z0-9_]+)"', "".join(p.read_text() for p in swift.rglob("*.swift"))))
    tables = {l: android(l) for l in LANGS}
    strings = {}
    for key in sorted(used):
        loc = {}
        for i, l in enumerate(LANGS):
            v = IOS[key][i] if key in IOS else tables[l].get(key)
            if v is not None:
                loc[l] = {"stringUnit": {"state": "translated", "value": v}}
        if "en" in loc:
            strings[key] = {"extractionState": "manual", "localizations": loc}
    catalog = {"sourceLanguage": "en", "strings": strings, "version": "1.0"}
    dest = swift / "Resources/Localizable.xcstrings"
    dest.write_text(json.dumps(catalog, ensure_ascii=False, indent=2) + "\n")
    missing = [k for k, v in strings.items() if len(v["localizations"]) < 3]
    print(f"{len(strings)} strings written to {dest.relative_to(ROOT)}; incomplete: {missing}")


if __name__ == "__main__":
    main()
