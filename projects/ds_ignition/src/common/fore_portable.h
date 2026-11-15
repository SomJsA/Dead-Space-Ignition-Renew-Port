// Portable C resource primitives shared by the Windows and Android hosts.
//
// This header deliberately contains no ReXGlue, SDL, Win32, or Android types.
// The platform-specific container decoders feed decoded FORE bytes into this
// layer, which keeps the descriptor pairing rule identical on every target.

#ifndef DS_IGNITION_FORE_PORTABLE_H_
#define DS_IGNITION_FORE_PORTABLE_H_

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define DS_FORE_CODEC_ABI_VERSION 3u
#define DS_FORE_POINTER_WORD_COUNT 4u

typedef struct ds_fore_record {
  size_t payload_offset;
  uint32_t format_word;
  uint32_t base_bytes;
  uint32_t mip_bytes;
  uint32_t ordinal;
  uint32_t pointer_words[DS_FORE_POINTER_WORD_COUNT];
} ds_fore_record;

typedef struct ds_fore_record_pair {
  ds_fore_record xbox;
  ds_fore_record ps3;
} ds_fore_record_pair;

typedef struct ds_fore_section {
  size_t offset;
  size_t size;
} ds_fore_section;

// Texture descriptor placements used by the three resource families.  The
// Xbox System Override record is laid out differently from the Xbox
// Hardware/Software records; the PS3 has the same split.  Keeping the
// placement in the C ABI makes the converter front-end platform-neutral.
typedef enum ds_fore_texture_layout {
  DS_FORE_TEXTURE_XBOX_STANDARD = 1,
  DS_FORE_TEXTURE_XBOX_SYSTEM_OVERRIDE = 2,
  DS_FORE_TEXTURE_PS3_STANDARD = 3,
  DS_FORE_TEXTURE_PS3_SYSTEM_OVERRIDE = 4
} ds_fore_texture_layout;

typedef struct ds_fore_texture_record {
  size_t record_offset;
  uint32_t payload_offset;
  uint32_t format_word;
  uint32_t descriptor_word;
  uint32_t width;
  uint32_t height;
  uint32_t ordinal;
} ds_fore_texture_record;

// Read a big-endian 32-bit value without relying on host endianness.
uint32_t ds_fore_read_be32(const uint8_t* bytes);

// Validate a decoded FORE header and expose its platform-local section table.
// The section bytes are never copied here: callers provide storage for the
// table and decide separately how a proven payload translator handles them.
// section_count receives the full count even when capacity is smaller, so a
// caller can query the required storage with sections == NULL.
int ds_fore_parse_section_table(const uint8_t* payload, size_t payload_size,
                                ds_fore_section* sections, size_t capacity,
                                size_t* section_count, uint32_t* version,
                                uint32_t* content_hash, uint32_t* anchor);

// Scan decoded FORE bytes for records whose first word equals format_word.
// Records are 15 big-endian words (60 bytes), matching the descriptor probe.
// The return value is the total number found; records beyond capacity are
// counted but not written.
size_t ds_fore_scan_records(const uint8_t* payload, size_t payload_size,
                            uint32_t format_word, ds_fore_record* records,
                            size_t capacity);

// Scan one of the four known texture record placements.  Xbox records expose
// width/height as zero because the Xenos descriptor stores packed GPU fields;
// PS3 records expose the packed width/height word directly.  The return value
// counts all valid records even when capacity is smaller than the result.
size_t ds_fore_scan_texture_records(const uint8_t* payload, size_t payload_size,
                                    ds_fore_texture_layout layout,
                                    ds_fore_texture_record* records,
                                    size_t capacity);

// A platform-neutral pairing key. Pointer fields are intentionally excluded:
// they are zif-local and can move between Xbox 360 and PS3.
int ds_fore_record_key_equal(const ds_fore_record* left,
                             const ds_fore_record* right);

// Pair records by format/base/mip and ordinal. Returns the number of pairs;
// pairs beyond capacity are counted but not written.
size_t ds_fore_pair_records(const ds_fore_record* xbox, size_t xbox_count,
                            const ds_fore_record* ps3, size_t ps3_count,
                            ds_fore_record_pair* pairs, size_t capacity);

// Rebase a decoded pointer field safely. This is used only after a converter
// has proven that the target lies inside the destination payload.
int ds_fore_rebase_pointer(uint32_t source, int64_t delta,
                           size_t destination_size, uint32_t* rebased);

// Rebase a pointer/offset known to be relative to a source FORE anchor. This
// is stricter than adding a delta: the source value must lie at or after the
// source anchor and the result must remain inside the destination payload.
int ds_fore_rebase_anchor_relative(uint32_t source_value,
                                   uint32_t source_anchor,
                                   uint32_t destination_anchor,
                                   size_t destination_size,
                                   uint32_t* rebased);

#ifdef __cplusplus
}  // extern "C"
#endif

#endif  // DS_IGNITION_FORE_PORTABLE_H_
