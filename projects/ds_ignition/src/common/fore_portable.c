// Portable C implementation of the shared FORE descriptor primitives.

#include "fore_portable.h"

#include <limits.h>

uint32_t ds_fore_read_be32(const uint8_t* bytes) {
  if (bytes == NULL) {
    return 0u;
  }
  return ((uint32_t)bytes[0] << 24) | ((uint32_t)bytes[1] << 16) |
         ((uint32_t)bytes[2] << 8) | (uint32_t)bytes[3];
}

size_t ds_fore_scan_records(const uint8_t* payload, size_t payload_size,
                            uint32_t format_word, ds_fore_record* records,
                            size_t capacity) {
  const size_t record_bytes = 15u * sizeof(uint32_t);
  size_t found = 0u;
  uint32_t ordinal = 0u;

  if (payload == NULL || payload_size < record_bytes) {
    return 0u;
  }

  for (size_t at = 0u; at + record_bytes <= payload_size; at += 4u) {
    if (ds_fore_read_be32(payload + at) != format_word) {
      continue;
    }

    if (records != NULL && found < capacity) {
      ds_fore_record* record = &records[found];
      record->payload_offset = at;
      record->format_word = format_word;
      record->base_bytes = ds_fore_read_be32(payload + at + 4u);
      record->mip_bytes = ds_fore_read_be32(payload + at + 8u);
      record->ordinal = ordinal;
      for (size_t i = 0u; i < DS_FORE_POINTER_WORD_COUNT; ++i) {
        record->pointer_words[i] =
            ds_fore_read_be32(payload + at + (11u + i) * 4u);
      }
    }
    ++found;
    ++ordinal;
  }
  return found;
}

int ds_fore_record_key_equal(const ds_fore_record* left,
                             const ds_fore_record* right) {
  if (left == NULL || right == NULL) {
    return 0;
  }
  return left->format_word == right->format_word &&
         left->base_bytes == right->base_bytes &&
         left->mip_bytes == right->mip_bytes &&
         left->ordinal == right->ordinal;
}

size_t ds_fore_pair_records(const ds_fore_record* xbox, size_t xbox_count,
                            const ds_fore_record* ps3, size_t ps3_count,
                            ds_fore_record_pair* pairs, size_t capacity) {
  size_t found = 0u;
  if (xbox == NULL || ps3 == NULL) {
    return 0u;
  }

  for (size_t i = 0u; i < xbox_count; ++i) {
    for (size_t j = 0u; j < ps3_count; ++j) {
      if (!ds_fore_record_key_equal(&xbox[i], &ps3[j])) {
        continue;
      }
      if (pairs != NULL && found < capacity) {
        pairs[found].xbox = xbox[i];
        pairs[found].ps3 = ps3[j];
      }
      ++found;
      break;
    }
  }
  return found;
}

int ds_fore_rebase_pointer(uint32_t source, int64_t delta,
                           size_t destination_size, uint32_t* rebased) {
  int64_t value;
  if (rebased == NULL || destination_size > (size_t)UINT32_MAX) {
    return 0;
  }
  value = (int64_t)source + delta;
  if (value < 0 || value >= (int64_t)destination_size ||
      value > (int64_t)UINT32_MAX) {
    return 0;
  }
  *rebased = (uint32_t)value;
  return 1;
}
