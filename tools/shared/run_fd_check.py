"""Run the freestanding NDK test ELF in Unicorn. No phone required."""
import sys
from elftools.elf.elffile import ELFFile
from unicorn import Uc, UC_ARCH_ARM64, UC_MODE_ARM
from unicorn.arm64_const import UC_ARM64_REG_LR, UC_ARM64_REG_SP, UC_ARM64_REG_X0, UC_ARM64_REG_PC

with open(sys.argv[1], 'rb') as binary:
    elf = ELFFile(binary)
    cpu = Uc(UC_ARCH_ARM64, UC_MODE_ARM)
    cpu.mem_map(0x10000, 0x800000)
    for section in elf.iter_segments():
        if section['p_type'] == 'PT_LOAD':
            cpu.mem_write(section['p_vaddr'], section.data())
    end = 0x700000
    cpu.reg_write(UC_ARM64_REG_SP, 0x800000)
    cpu.reg_write(UC_ARM64_REG_LR, end)
    cpu.emu_start(elf.header.e_entry, end, count=500000)
    assert cpu.reg_read(UC_ARM64_REG_PC)==end, "Harness did not return"
    result=cpu.reg_read(UC_ARM64_REG_X0)
    if result:
        raise AssertionError(f'Failed at check_fd.c line {result}')
    print("PASS ARM64 C and Android C++ read modes, simulated path denial, normal reopen, independent cursors beyond 4 GiB, wrong file, writes, truncation and map failure")
