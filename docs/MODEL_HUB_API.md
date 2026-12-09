<!-- SPDX-License-Identifier: Apache-2.0 -->
<!-- Kept in step with the hub's own copy (neo_mambi_backend_go/models_hub/docs/API.md). -->
# Neo Mambí model delivery API

Neo Mambí IA Chat runs open language models entirely on the device. The models
it offers are published in two equivalent ways, and anyone may use either:

| Path | Base URL | Best for |
|---|---|---|
| **Direct HTTPS** | `https://cdn.neomambi.com/neo-mambi-models/files/…` | Any HTTP client. Resumable with `Range`. |
| **CAVS sync** | `https://models.neomambi.com` | Clients with a CAVS DB library: chunked, resumable, verified per chunk, and an update downloads only the chunks that changed. |

No account, key or token is needed. Both paths serve the same bytes, and every
file is pinned to a Hugging Face commit and a SHA-256.

## 1. The catalogue

```
GET https://models.neomambi.com/v1/catalog
```

```json
{
  "models": [
    {
      "name": "Qwen2.5-1.5B-Instruct",
      "modelId": "litert-community/Qwen2.5-1.5B-Instruct",
      "modelFile": "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
      "commitHash": "5e6e7a58d03777898b31330a15d2e0a5a9107de3",
      "sizeInBytes": 1597922856,
      "sha256": "c4a9b7289365ab80fe599b844b77ad253eb3c53fb0e5d963d699146a6f01255e",
      "license": "apache-2.0",
      "licenseUrl": "https://www.apache.org/licenses/LICENSE-2.0",
      "sourceUrl": "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/5e6e7a58…/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
      "cavs": {
        "namespace": "iachat",
        "key": "models/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
        "version": 1,
        "blake3": "…",
        "chunking": { "algorithm": "fastcdc", "min": 262144, "avg": 1048576, "max": 4194304, "compression": "none" }
      },
      "directUrl": "https://cdn.neomambi.com/neo-mambi-models/files/5e6e7a58…/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm"
    }
  ]
}
```

| Field | Meaning |
|---|---|
| `name` | Display name, unique in the catalogue. |
| `modelId`, `commitHash` | The Hugging Face repository and commit the file comes from. |
| `modelFile` | File name. The files are LiteRT-LM bundles (`.litertlm`). |
| `sizeInBytes`, `sha256` | Size and SHA-256 of the whole file: the same values Hugging Face publishes for it. **Always verify the SHA-256** after a download, whichever path you use. |
| `license`, `licenseUrl` | SPDX id and text of the model's licence. You must follow it. |
| `sourceUrl` | The original file on Hugging Face. |
| `cavs` | Where the file lives in the CAVS DB library (section 3). `blake3` is CAVS DB's hash of the whole file. |
| `directUrl` | The whole file over HTTPS (section 2). |

The IA Chat app reads the same fields from its own catalogue
(`https://api.neomambi.com/iachat/models?v=2`), which adds the app's UI
settings. That second, independent source is the app's trust anchor: it holds
the SHA-256 the downloaded file must match.

## 2. Direct HTTPS download

```sh
curl -fL -C - -o model.litertlm "$DIRECT_URL"
echo "$SHA256  model.litertlm" | shasum -a 256 -c -
```

- `Range: bytes=<from>-` is supported (`206 Partial Content`, `Accept-Ranges: bytes`),
  so an interrupted download can be resumed. Send `If-Range: <etag>` to be
  sure the file did not change between attempts; if it did you get the whole
  file (`200`).
- URLs contain the commit hash and never change content: they can be cached
  forever (`Cache-Control: immutable`).
- Served from Cloudflare R2 through Cloudflare's network.

## 3. CAVS sync

A CAVS DB pull fetches a model as content-defined chunks. Each chunk is
verified when it arrives, an interrupted pull keeps what it already has, and a
new version of a model only transfers the chunks that differ.

The server is a read-only CAVS DB server. A pull uses two requests:

**a) The manifest**

```
GET /v1/objects/manifest?ns=iachat&key=<cavs.key>&version=<cavs.version>
```

```json
{
  "object":  { "namespace": "iachat", "key": "models/…", "version": 1,
               "logical_hash": "<blake3 of the file>", "logical_length": 1597922856, "…": "…" },
  "storage": { "chunks": [ { "hash": "<blake3 of the chunk>", "logical_offset": 0,
                             "logical_length": 1048576, "stored_length": 1048576 }, "…" ],
               "root_hash": "…", "compression": "none", "encrypted": false, "…": "…" }
}
```

**b) The chunks you do not have**, in batches of at most 4096:

```
POST /v1/sync/chunks
Content-Type: application/json

{ "chunks": ["<hex hash>", "…"] }
```

The response is a binary frame stream:

```
"CDBSYNC1"                      8 bytes, magic
count                           u32 little-endian
count × frame:
  hash        32 bytes          BLAKE3-256 of the chunk's raw bytes
  flags       u32 LE            0 for these models (no compression, no encryption)
  len_raw     u32 LE            raw length
  stored_len  u32 LE            length of the bytes that follow
  stored      stored_len bytes
```

Verify every frame: `BLAKE3(stored)` must equal `hash` (with `flags = 0` the
stored bytes are the raw bytes), and the server only sends chunks you asked
for. Write the chunks at their `logical_offset` (or in manifest order), then
check the whole file against the catalogue's `sha256`.

Clients built on CAVS DB do all of this with its pull client; it is just
HTTP, so any language can implement it.

Other read-only routes are open too (`GET /v1/objects/history`,
`GET /v1/models`, `POST /v1/sync/plan`, `POST /v1/sync/have`, …). Every route
that writes answers `403`.

## Fair use

The hub has per-client limits: about 20 requests per second (bursts of 80)
and 4 concurrent chunk transfers. Over the limit you get `429` with
`Retry-After`; wait and retry. `GET /healthz` is never limited. For bulk or
repeated downloads please use the direct HTTPS path.

## Licences

The models are redistributed unmodified under their own licences, listed per
model in the catalogue: Gemma 4 E2B/E4B (Apache-2.0), Qwen2.5-1.5B-Instruct
(Apache-2.0) and DeepSeek-R1-Distill-Qwen-1.5B (MIT), all as converted to
LiteRT-LM by the `litert-community` organisation on Hugging Face.

## Security

Report problems to **admin@neomambi.com**.
