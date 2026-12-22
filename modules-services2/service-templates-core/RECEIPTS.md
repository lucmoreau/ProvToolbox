# Receipts: the hash and the signature of a record

A client that submits records to `provapi/statements` can ask for a receipt of each: a *hash*, to detect that the record
was changed later, and a *signature* of that hash, which anybody can check and which the service cannot deny.

| Request header | Response header | Holds |
|---|---|---|
| `Accept-PROV-Hash: SHA3-512` | `PROV-Hash` | base64 of a JSON object, algorithm to digest |
| `Accept-PROV-Signature: Ed25519` | `PROV-Signature` | a JSON Web Signature (RFC 7515), in compact form |

There is one header of each kind per record submitted, in the order of the records. A composite is one record: its hash
covers the lines of its elements. When the receipts take more than 6 KB, none is returned, because Tomcat refuses
longer headers; `PROV-Receipts-Omitted` gives the number of records instead, and the client gets the receipts here:

| Address, under `provapi` | Gives |
|---|---|
| `hash/template/<template>/<id>` | the hash that the store kept |
| `rehash/template/<template>/<id>` | the hash of the record as it is now, and whether it is the one kept |
| `signature/template/<template>/<id>` | the signed receipt that the store kept; 404 if there is none |
| `receipt-keys` | the public keys, as a JSON Web Key Set; 404 if the service does not sign |

A hash and a signature are given to the user who submitted the record, not to its other readers.

## What is hashed

SHA3-512 of `<id>,<line>`, where the line is the record's CSV as `template/<template>/<id>.csv` gives it, without its end
of line. For a composite, of `<id>,<template>,<number of elements>`, then the line of each element, separated by line
feeds. Since 2.6.1 every text that contains a comma, a double quote or a line break is quoted, whatever the catalogue, so
that two records never share a line (T60). For a record with such a text stored by an earlier version, `rehash` answers
`"SHA3-512.check": "false"` and `"SHA3-512.check.unescaped": "true"`: its hash is that of the former line, it was not changed.

## What is signed

```json
{"iss": "http://localhost:7410/plot/provapi",
 "record": "http://localhost:7410/plot/provapi/template/org.openprovenance.templates.fs.FileTransforming/5",
 "principal": "luc", "iat": 1782142873, "SHA3-512": "f69a4e91..."}
```

The service, the IRI of the record, the user who submitted it (left out when nobody is logged in), the time in seconds,
and the hash. The header of the signature is `{"alg": "Ed25519", "typ": "prov-receipt+jwt", "kid": ...}`.

It proves that the service said this. It does **not** prove who submitted the record: `principal` and `iat` are the
service's word. A submitter who must not be able to deny a record has to sign what they submit with a
key of their own; a template can have a variable for that signature.

## Making a service sign

```sh
openssl genpkey -algorithm ed25519 -out receipt.pem
openssl pkey -in receipt.pem -pubout -out receipt.pub.pem
```

| Template configuration | or environment | |
|---|---|---|
| `receipt.key` | `RECEIPT_KEY` | the file of the private key (PKCS#8, PEM, not encrypted) |
| `receipt.retired.keys` | `RECEIPT_RETIRED_KEYS` | the files of the public keys of former private keys, separated by `:` |

Without a key, the service returns hashes only. With a key that it cannot use, it does not start. Records stored before
the key was configured have no signature. The column `signature` is added to `record_index` when the service starts.

- **Keep the private key out of the database and its backups.** Whoever has both can forge a record and its receipt.
- **To change the key**, configure the new one, and add the public key of the old one to the retired keys: old receipts
  still need it.
- **Publish the public key somewhere else too**, such as the organisation's web site. In a service with a login,
  `receipt-keys` needs one as well; and a key read from the service that one is checking proves less.

## Checking a receipt

In Java, `ReceiptSigner.verify(receipt, keySet)` gives the content, or throws an exception. With `openssl` 3, given the
receipt in `r.jws`: the signature is valid if this says so, and the record is the same if the hash of its line is the
one in the second part of the receipt.

```sh
b64() { tr '_-' '/+' | awk '{while (length($0) % 4) $0 = $0 "="; print}' | base64 --decode; }
cut -d. -f1,2 r.jws | tr -d '\n' > signed; cut -d. -f3 r.jws | b64 > signature; cut -d. -f2 r.jws | b64
openssl pkeyutl -verify -pubin -inkey receipt.pub.pem -rawin -in signed -sigfile signature
```
