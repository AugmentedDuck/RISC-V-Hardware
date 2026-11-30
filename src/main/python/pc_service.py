import sys
import serial

MEM_SIZE = 0x10000
RESULT_ADDR = 0x8000
DUMP_ADDR = 0x8100

port, binfile = sys.argv[1], sys.argv[2]

mem = bytearray(MEM_SIZE)
prog = open(binfile, "rb").read()
mem[:len(prog)] = prog

print("RUNNING...")

with serial.Serial(port, 115200, timeout=2) as ser:
    ser.reset_input_buffer()
    ser.write(b"\x01")  # start signal
    last_read = None
    dumped = False

    while True:
        hdr = b""
        while len(hdr) < 5:
            b = ser.read(1)
            if not b:
                sys.exit(f"timeout after {len(hdr)} bytes: {hdr.hex()}")
            hdr += b
        cmd = hdr[0]
        addr = int.from_bytes(hdr[1:], "little") & ~3
        
        if addr + 4 > MEM_SIZE:
            sys.exit(f"bad address {addr:#x}")
        
        if cmd == 0:  # read word
            if addr == last_read:  # same address twice in a row: j .
                break
            last_read = addr
            ser.write(mem[addr:addr + 4])
        else:  # write word
            last_read = None
            mask = ser.read(1)[0]
            data = ser.read(4)
            for i in range(4):
                if mask >> i & 1:
                    mem[addr + i] = data[i]
            ser.write(b"\x00")
            if addr == DUMP_ADDR + 4 * 31:  # x31 written: ecall dump complete
                dumped = True
                break

print("result:", int.from_bytes(mem[RESULT_ADDR:RESULT_ADDR + 4], "little"))
if dumped:
    for i in range(1, 32):
        v = int.from_bytes(mem[DUMP_ADDR + 4 * i:DUMP_ADDR + 4 * i + 4], "little")
        print(f"x{i:<2} = {v:#010x} ({v})")