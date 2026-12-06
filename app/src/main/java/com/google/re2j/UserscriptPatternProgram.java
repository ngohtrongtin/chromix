package com.google.re2j;

/** Narrow adapter for the pinned RE2/J 1.8 dependency; no Chrome internals are involved. */
public final class UserscriptPatternProgram {
    private UserscriptPatternProgram() { }

    /** Header [format, start], then instructions indexed by pc + 1. Captures are discarded. */
    public static int[][] encode(Pattern pattern) {
        Prog prog = pattern.re2().prog;
        if (prog.numInst() > 8192) throw new IllegalArgumentException("正则编译结果过大，请简化重复或分组");
        int[][] result = new int[prog.numInst() + 1][];
        result[0] = new int[]{1, prog.start};
        for (int pc = 0; pc < prog.numInst(); pc++) {
            Inst item = prog.getInst(pc);
            int[] encoded;
            switch (item.op) {
                case Inst.FAIL: encoded = new int[]{0}; break;
                case Inst.MATCH: encoded = new int[]{1}; break;
                case Inst.NOP: case Inst.CAPTURE: encoded = new int[]{2, item.out}; break;
                case Inst.ALT: case Inst.ALT_MATCH: encoded = new int[]{3, item.out, item.arg}; break;
                case Inst.EMPTY_WIDTH:
                    int flags = 0;
                    if ((item.arg & Utils.EMPTY_BEGIN_LINE) != 0) flags |= 1;
                    if ((item.arg & Utils.EMPTY_END_LINE) != 0) flags |= 2;
                    if ((item.arg & Utils.EMPTY_BEGIN_TEXT) != 0) flags |= 4;
                    if ((item.arg & Utils.EMPTY_END_TEXT) != 0) flags |= 8;
                    if ((item.arg & Utils.EMPTY_WORD_BOUNDARY) != 0) flags |= 16;
                    if ((item.arg & Utils.EMPTY_NO_WORD_BOUNDARY) != 0) flags |= 32;
                    encoded = new int[]{4, item.out, flags}; break;
                case Inst.RUNE: case Inst.RUNE1: case Inst.RUNE_ANY: case Inst.RUNE_ANY_NOT_NL:
                    int[] runes = item.runes;
                    if ((item.arg & RE2.FOLD_CASE) != 0) {
                        java.util.TreeSet<Integer> folded = new java.util.TreeSet<>();
                        int rune = runes[0];
                        while (folded.add(rune)) {
                            if (folded.size() > 32) throw new IllegalArgumentException("正则大小写折叠异常");
                            rune = Unicode.simpleFold(rune);
                        }
                        runes = new int[folded.size() * 2]; int index = 0;
                        for (int value : folded) { runes[index++] = value; runes[index++] = value; }
                    }
                    if (runes.length == 1) runes = new int[]{runes[0], runes[0]};
                    encoded = new int[runes.length + 2]; encoded[0] = 5; encoded[1] = item.out;
                    System.arraycopy(runes, 0, encoded, 2, runes.length); break;
                default: throw new IllegalArgumentException("不支持的正则指令");
            }
            result[pc + 1] = encoded;
        }
        return result;
    }
}
