// Portable C implementation of the shared FORE descriptor primitives.

#include "fore_portable.h"

#include <limits.h>
#include <string.h>

uint32_t ds_fore_read_be32(const uint8_t* bytes) {
  if (bytes == NULL) {
    return 0u;
  }
  return ((uint32_t)bytes[0] << 24) | ((uint32_t)bytes[1] << 16) |
         ((uint32_t)bytes[2] << 8) | (uint32_t)bytes[3];
}

int ds_fore_parse_section_table(const uint8_t* payload, size_t payload_size,
                                ds_fore_section* sections, size_t capacity,
                                size_t* section_count, uint32_t* version,
                                uint32_t* content_hash, uint32_t* anchor) {
  size_t anchor_offset;
  size_t table_offset;
  uint32_t parsed_version;
  uint32_t parsed_anchor;
  uint32_t previous = 0u;
  size_t count = 0u;

  if (payload == NULL || section_count == NULL || payload_size < 0x70u ||
      memcmp(payload, "FORE", 4u) != 0) {
    return 0;
  }

  parsed_version = ds_fore_read_be32(payload + 0x10u);
  if (parsed_version == 1u) {
    anchor_offset = 0x54u;
    table_offset = 0x5Cu;
  } else if (parsed_version == 2u) {
    anchor_offset = 0x64u;
    table_offset = 0x68u;
  } else {
    return 0;
  }

  parsed_anchor = ds_fore_read_be32(payload + anchor_offset);
  if ((size_t)parsed_anchor <= table_offset ||
      (size_t)parsed_anchor > payload_size) {
    return 0;
  }

  for (size_t at = table_offset; at + sizeof(uint32_t) <= parsed_anchor;
       at += sizeof(uint32_t)) {
    const uint32_t value = ds_fore_read_be32(payload + at);
    if (value <= previous || value >= parsed_anchor) {
      break;
    }
    previous = value;
    ++count;
  }
  if (count == 0u) {
    return 0;
  }

  if (sections != NULL) {
    const size_t write_count = capacity < count ? capacity : count;
    for (size_t i = 0u; i < write_count; ++i) {
      const uint32_t start = ds_fore_read_be32(
          payload + table_offset + i * sizeof(uint32_t));
      const uint32_t end = (i + 1u < count)
                               ? ds_fore_read_be32(payload + table_offset +
                                                   (i + 1u) * sizeof(uint32_t))
                               : parsed_anchor;
      if (end <= start) {
        return 0;
      }
      sections[i].offset = (size_t)start;
      sections[i].size = (size_t)(end - start);
    }
  }
  *section_count = count;
  if (version != NULL) {
    *version = parsed_version;
  }
  if (content_hash != NULL) {
    *content_hash = ds_fore_read_be32(payload + 0x14u);
  }
  if (anchor != NULL) {
    *anchor = parsed_anchor;
  }
  return 1;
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

size_t ds_fore_scan_texture_records(const uint8_t* payload, size_t payload_size,
                                    ds_fore_texture_layout layout,
                                    ds_fore_texture_record* records,
                                    size_t capacity) {
  size_t record_bytes;
  size_t marker_word;
  size_t offset_word;
  size_t format_word;
  size_t descriptor_word;
  int xbox_layout;
  size_t found = 0u;

  if (payload == NULL) {
    return 0u;
  }
  switch (layout) {
    case DS_FORE_TEXTURE_XBOX_STANDARD:
      record_bytes = 60u;
      marker_word = 3u;
      offset_word = 11u;
      format_word = 5u;
      descriptor_word = 7u;
      xbox_layout = 1;
      break;
    case DS_FORE_TEXTURE_XBOX_SYSTEM_OVERRIDE:
      record_bytes = 60u;
      marker_word = 7u;
      offset_word = 0u;
      format_word = 9u;
      descriptor_word = 11u;
      xbox_layout = 1;
      break;
    case DS_FORE_TEXTURE_PS3_STANDARD:
      record_bytes = 32u;
      marker_word = 0u;
      offset_word = 3u;
      format_word = 5u;
      descriptor_word = 7u;
      xbox_layout = 0;
      break;
    case DS_FORE_TEXTURE_PS3_SYSTEM_OVERRIDE:
      record_bytes = 32u;
      marker_word = 4u;
      offset_word = 0u;
      format_word = 1u;
      descriptor_word = 3u;
      xbox_layout = 0;
      break;
    default:
      return 0u;
  }

  for (size_t at = 0u; at + record_bytes <= payload_size; at += 4u) {
    const uint32_t marker = ds_fore_read_be32(payload + at + marker_word * 4u);
    const uint32_t offset = ds_fore_read_be32(payload + at + offset_word * 4u);
    const uint32_t format = ds_fore_read_be32(payload + at + format_word * 4u);
    const uint32_t descriptor =
        ds_fore_read_be32(payload + at + descriptor_word * 4u);
    uint32_t width = 0u;
    uint32_t height = 0u;

    if ((xbox_layout && marker != 0xFFFF0000u) ||
        (!xbox_layout && marker != 0x00010000u) || offset == 0u ||
        (offset & 3u) != 0u || format == 0u) {
      continue;
    }
    if (!xbox_layout) {
      width = descriptor >> 16;
      height = descriptor & 0xFFFFu;
      if (width < 4u || height < 4u || width > 4096u || height > 4096u ||
          (width & 3u) != 0u || (height & 3u) != 0u) {
        continue;
      }
    }
    if (records != NULL && found < capacity) {
      records[found].record_offset = at;
      records[found].payload_offset = offset;
      records[found].format_word = format;
      records[found].descriptor_word = descriptor;
      records[found].width = width;
      records[found].height = height;
      records[found].ordinal = (uint32_t)found;
    }
    ++found;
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

int ds_fore_rebase_anchor_relative(uint32_t source_value,
                                   uint32_t source_anchor,
                                   uint32_t destination_anchor,
                                   size_t destination_size,
                                   uint32_t* rebased) {
  uint64_t target;
  if (rebased == NULL || source_value < source_anchor ||
      destination_size > (size_t)UINT32_MAX) {
    return 0;
  }
  target = (uint64_t)destination_anchor +
           ((uint64_t)source_value - (uint64_t)source_anchor);
  if (target >= destination_size || target > UINT32_MAX) {
    return 0;
  }
  *rebased = (uint32_t)target;
  return 1;
}
