import sys
import serial

MEM_SIZE = 0x10000
RESULT_ADDR = 0x8000

port, binfile = sys.argv[1], sys.argv[2]
mem = bytearray(MEM_SIZE)
prog = open(binfile, "rb").read()
mem[:len(prog)] = prog

print("STARTING...")

with serial.Serial(port, 115200) as ser:
    ser.reset_input_buffer()
    ser.write(b"\x01")  # start signal
    print("START SIGNAL SENT...")
    last_read = None
    
    while True:
        print("LOOPING...")
        cmd = ser.read(1)[0]
        addr = int.from_bytes(ser.read(4), "little") & ~3
        
        if addr + 4 > MEM_SIZE:
            sys.exit(f"bad address {addr:#x}")
        else:
            print(f"Address {addr:#x}")
        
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

print("result:", int.from_bytes(mem[RESULT_ADDR:RESULT_ADDR + 4], "little"))