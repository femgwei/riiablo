package com.riiablo.attributes;

import java.util.Iterator;

import com.riiablo.codec.excel.ItemStatCost;
import com.riiablo.io.BitOutput;
import com.riiablo.logger.LogManager;
import com.riiablo.logger.Logger;
import com.riiablo.logger.MDC;

public class StatListWriter {
  private static final Logger log = LogManager.getLogger(StatListWriter.class);

  public StatRef write(StatListRef stats, StatRef stat, BitOutput bits, boolean cs) {
    final ItemStatCost.Entry entry = stat.entry();
    if (log.traceEnabled()) log.traceEntry("write(stats: {}, stat: {} ({}), bits: {}, cs: {})", stats, stat, entry, bits, cs);
    if (cs) {
      log.trace("Writing as character stat {}", stat.debugString());
      writeCharacterBits(bits, stat.encodedParams(), entry.CSvParam, true);
      writeCharacterBits(bits, stat.encodedValues(), entry.CSvBits, entry.CSvSigned);
    } else {
      log.trace("Writing as standard stat {}", stat.debugString());
      bits.write63u(stat.encodedParams(), entry.Save_Param_Bits);
      bits.write63u(stat.table().decode(stat.id(), stat.encodedValues()) + entry.Save_Add, entry.Save_Bits);
    }
    return stat;
  }

  public StatRef write(StatListRef stats, short stat, BitOutput bits, boolean cs) {
    return write(stats, stats.get(stat), bits, cs);
  }

  public void write(StatListRef stats, BitOutput bits, boolean cs) {
    for (Iterator<StatRef> it = stats.iterator(); it.hasNext();) {
      final StatRef stat = it.next();
      final short id = stat.id();
      try {
        MDC.put("stat", id);
        bits.write15u(id, Stat.BITS);
        final byte numEncoded = Stat.getNumEncoded(id);
        try {
          if (numEncoded > 1) {
            MDC.put("numEncoded", numEncoded);
            MDC.put("encodedStat", id);
          }
          write(stats, stat, bits, cs);
          for (short j = 1; j < numEncoded; j++) {
            final StatRef next = it.next();
            assert next.id() == id + j : String.format(
                "it.next(%s) != %d : getNumEncoded(%s)[%d..%d]", next, id + j, id + j, id, id + numEncoded - 1);
            MDC.put("encodedStat", next.id());
            write(stats, stat, bits, cs);
          }
        } finally {
          MDC.remove("encodedStat");
          MDC.remove("numEncoded");
        }
      } finally {
        MDC.remove("stat");
      }
    }

    bits.write15u(Stat.NONE, Stat.BITS);
  }

  public void write(StatList stats, BitOutput bits, int flags) {
    // The item header flags declare which property lists follow.  A list may
    // legitimately be empty (for example a runeword with no extra rune
    // properties), but its 0x1ff terminator must still be emitted.  The old
    // implementation iterated only numLists(), silently omitting declared
    // trailing lists and shifting the next D2S section.
    final int numLists = Math.max(stats.numLists(), highestList(flags) + 1);
    for (int i = 0; i < numLists; i++) {
      if (((flags >> i) & 1) == 1 && i < stats.numLists()) {
        try {
          MDC.put("propList", StatListFlags.itemToString(i)); // assert only items will be serialized
          write(stats.get(i), bits, false);
        } finally {
          MDC.remove("propList");
        }
      } else if (((flags >> i) & 1) == 1) {
        // Declared but not materialized list: native format still carries an
        // empty stat stream so the reader remains aligned.
        bits.write15u(Stat.NONE, Stat.BITS);
      }
    }

    if (flags == StatListFlags.FLAG_NONE) {
      bits.write15u(Stat.NONE, Stat.BITS);
    }
  }

  private static void writeCharacterBits(BitOutput bits, int value, int width, boolean signed) {
    if (width <= 0) return;
    if (signed) {
      if (width <= 32) bits.write32(value, width);
      else bits.write64(value, width);
    } else {
      // The reader stores unsigned 32-bit stats (including level 99 XP) in an int.
      // Widen the bit pattern without sign extension, retaining narrower field checks.
      bits.write63u(Integer.toUnsignedLong(value), width);
    }
  }

  private static int highestList(int flags) {
    return flags == 0 ? -1 : 31 - Integer.numberOfLeadingZeros(flags);
  }

//  public Attributes read(Attributes attrs, BitInput bits, int flags) {
//    final StatList list = attrs.base().stats;
//    read(list, bits, flags);
//    return attrs;
//  }
}
