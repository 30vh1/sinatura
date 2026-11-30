#!/bin/sh
# Creates a throwaway test PKI in $1: root CA, RSA and EC signers, a TSA, and an empty CRL.
set -e
D="$1"; mkdir -p "$D"; cd "$D"
[ -f done ] && exit 0
cat > ca.cnf <<'CNF'
[ ca ]
default_ca = root
[ root ]
dir = .
database = index.txt
serial = serial
crlnumber = crlnumber
default_md = sha256
default_crl_days = 3650
[ req ]
distinguished_name = dn
prompt = no
[ dn ]
CN = unused
[ v3_ca ]
basicConstraints = critical, CA:true
keyUsage = critical, keyCertSign, cRLSign
subjectKeyIdentifier = hash
[ v3_signer ]
basicConstraints = CA:false
keyUsage = critical, digitalSignature, nonRepudiation
crlDistributionPoints = URI:http://crl.sinatura.test/root.crl
authorityKeyIdentifier = keyid
[ v3_tsa ]
basicConstraints = CA:false
keyUsage = critical, digitalSignature, nonRepudiation
extendedKeyUsage = critical, timeStamping
crlDistributionPoints = URI:http://crl.sinatura.test/root.crl
authorityKeyIdentifier = keyid
[ tsa ]
default_tsa = tsa_config
[ tsa_config ]
serial = tsaserial
signer_digest = sha256
default_policy = 1.2.3.4.1
digests = sha256
accuracy = secs:1
ess_cert_id_alg = sha256
ess_cert_id_chain = no
CNF
touch index.txt; echo 01 > crlnumber; echo 01 > tsaserial
openssl req -x509 -new -newkey rsa:2048 -nodes -keyout root.key -out root.pem -days 3650 \
  -subj "/CN=Sinatura Test Root/O=Aiazo/C=ES" -config ca.cnf -extensions v3_ca 2>/dev/null
mk() { # name subj keyspec ext
  openssl req -utf8 -new -newkey "$3" -nodes -keyout "$1.key" -out "$1.csr" -subj "$2" -config ca.cnf 2>/dev/null
  openssl x509 -req -in "$1.csr" -CA root.pem -CAkey root.key -set_serial "0x$(openssl rand -hex 8)" \
    -days 1825 -sha256 -extfile ca.cnf -extensions "$4" -out "$1.pem" 2>/dev/null
  openssl x509 -in "$1.pem" -outform der -out "$1.der"
}
mk signer-rsa "/CN=Uxía Fernández/O=Aiazo/C=ES" rsa:2048 v3_signer
openssl ecparam -name prime256v1 -out ec.param
mk signer-ec "/CN=EC Test Signer/C=ES" ec:ec.param v3_signer
mk tsa "/CN=Sinatura Test TSA/C=ES" rsa:2048 v3_tsa
openssl x509 -in root.pem -outform der -out root.der
openssl ca -gencrl -config ca.cnf -keyfile root.key -cert root.pem -out root.crl.pem 2>/dev/null
openssl crl -in root.crl.pem -outform der -out root.crl
touch done
