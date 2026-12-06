// Executes the same RE2/J program used by native authorization. No JS backtracking.
(program, value) => {
  'use strict';
  if (!Array.isArray(program) || program[0]?.[0] !== 1) throw new Error('Missing URL rule program');
  const start = program[0][1], seen = new Uint32Array(program.length);
  const word = c => c >= 48 && c <= 57 || c >= 65 && c <= 90 || c >= 97 && c <= 122 || c === 95;
  let seeds = [], previous = -1, offset = 0, generation = 0;
  while (true) {
    const current = offset < value.length ? value.codePointAt(offset) : -1;
    const flags = (previous < 0 ? 5 : previous === 10 ? 1 : 0)
      | (current < 0 ? 10 : current === 10 ? 2 : 0)
      | (word(previous) !== word(current) ? 16 : 32);
    const stack = seeds, next = []; stack.push(start); generation++;
    while (stack.length) {
      const pc = stack.pop();
      if (seen[pc] === generation) continue;
      seen[pc] = generation;
      const instruction = program[pc + 1];
      switch (instruction[0]) {
        case 0: break;
        case 1: return true;
        case 2: stack.push(instruction[1]); break;
        case 3: stack.push(instruction[1], instruction[2]); break;
        case 4:
          if ((flags & instruction[2]) === instruction[2]) stack.push(instruction[1]);
          break;
        case 5:
          if (current < 0) break;
          for (let i = 2; i < instruction.length; i += 2) {
            if (current < instruction[i]) break;
            if (current <= instruction[i + 1]) { next.push(instruction[1]); break; }
          }
          break;
        default: throw new Error('Unsupported URL rule instruction');
      }
    }
    if (current < 0) return false;
    seeds = next; previous = current; offset += current > 0xffff ? 2 : 1;
  }
}
