import chisel3._
import chisel3.util._
// import circt.stage.ChiselStage
import _root_.circt.stage.ChiselStage

class riscv() extends Module {
  val io = IO(new Bundle {
    val rx = Input(Bool())

    val tx = Output(Bool())
    val realOperation = Output(Bool())
    val debug = Output(UInt(15.W))
  })

  //////////////////////////////////
  //
  //  FSM INIT
  //
  //////////////////////////////////
  val writeBack :: instructionFetch :: instructionDecode :: execute :: memoryAccess :: dump :: halt :: Nil = Enum(7)
  val stateReg = RegInit(instructionFetch)

  //////////////////////////////////
  //
  //  MODULES
  //
  //////////////////////////////////
  val bridge = Module(new MemBridge(868)) // 100 MHz / 115200 baud
  
  //////////////////////////////////
  //
  //  CONNECT MODULES
  //
  //////////////////////////////////
  io.tx               := bridge.io.tx
  
  bridge.io.rx        := io.rx
  bridge.io.req.valid := false.B
  bridge.io.req.bits  := 0.U.asTypeOf(new MemReq)

  //////////////////////////////////
  //
  //  REGISTERS
  //
  //////////////////////////////////
  val operation      = RegInit(0.U(32.W))
  val programCounter = RegInit(0.U(32.W))

  // Memory request control
  val reqSent        = RegInit(false.B)    // memory request already accepted by the bridge
  
  // Execution results
  val aluOut         = RegInit(0.U(32.W))  // execute result: ALU value, memory address or link address
  val jumpTarget     = RegInit(0.U(32.W))  // jal/jalr/branch target, computed in execute
  val takeJump       = RegInit(false.B)    // jump or taken branch, decided in execute
  val loadData       = RegInit(0.U(32.W))  // extended value returned by a load

  // Instruction validity indicator
  val realOp         = RegInit(false.B)    // latched "valid opcode" flag for the LED
  val dumpIdx        = RegInit(1.U(5.W))   // next register to send on ecall

  // General-purpose registers (x0-x31)
  val registers      = RegInit(VecInit(Seq.fill(31)(0.U(32.W))))

  //////////////////////////////////
  //
  //  DEBUG
  //
  //////////////////////////////////
  // Debug LEDs (bit 0 = LED1):
  //   [2:0]  FSM state: 0 writeBack, 1 fetch, 2 decode, 3 execute, 4 memoryAccess, 5 dump, 6 halt
  //   [3]    bridge started (PC script sent the start byte)
  //   [4]    memory request accepted, waiting for response
  //   [13:5] PC[10:2] (word address of the current instruction)
  //   [14]   TX activity detected (sticky)
  val txSeen = RegInit(false.B)

  when(bridge.io.started && !bridge.io.tx) { txSeen := true.B }  // latches once any start bit is sent

  io.debug := Cat(
    programCounter(10, 2), 
    txSeen, 
    reqSent, 
    bridge.io.started, 
    stateReg
  )

  io.realOperation := realOp


  //////////////////////////////////
  //
  //  RISC-V DECODING
  //
  //////////////////////////////////
  // ---------- Instruction Fields ----------
  val opcode = operation(6,0)
  val rd     = operation(11,7) 
  val funct3 = operation(14,12)
  val rs1    = operation(19,15)
  val rs2    = operation(24,20)
  val funct7 = operation(31,25)

  // ---------- Instruction Types ----------
  val isLui    = opcode === "b0110111".U
  val isAuipc  = opcode === "b0010111".U
  val isJal    = opcode === "b1101111".U
  val isJalr   = opcode === "b1100111".U
  val isBranch = opcode === "b1100011".U
  val isLoad   = opcode === "b0000011".U
  val isStore  = opcode === "b0100011".U
  val isOpImm  = opcode === "b0010011".U
  val isOp     = opcode === "b0110011".U
  val isSystem = opcode === "b1110011".U
  val isEcall  = opcode === "h00000073".U

  // ---------- Verification/Writes ----------
  val isReal   = isLui || isAuipc || isJal || isJalr || isBranch || isLoad  || isStore || isOpImm || isOp || isSystem
  val writesRd = isLui || isAuipc || isJal || isJalr || isLoad   || isOpImm || isOp

  // ---------- Immediate Generation (Sign-extended to 32 bits) ----------
  val immI = Cat(Fill(20, operation(31)), operation(31, 20))
  val immS = Cat(Fill(20, operation(31)), operation(31, 25), operation(11, 7))
  val immB = Cat(Fill(19, operation(31)), operation(31), operation(7), operation(30, 25), operation(11, 8), 0.U(1.W))
  val immU = Cat(operation(31, 12), 0.U(12.W))
  val immJ = Cat(Fill(11, operation(31)), operation(31), operation(19, 12), operation(20), operation(30, 21), 0.U(1.W))

  // ---------- Register Read (x0 is always 0) ----------
  val rs1Val = Mux(rs1 === 0.U, 0.U(32.W), registers(rs1 - 1.U))
  val rs2Val = Mux(rs2 === 0.U, 0.U(32.W), registers(rs2 - 1.U))

  // ---------- ALU ----------
  val aluB   = Mux(isOp, rs2Val, immI)   // second operand: register or immediate

  val shamt  = aluB(4, 0)
  val arith  = operation(30)             // selects SUB / SRA

  val aluRes = WireDefault(0.U(32.W))

  switch(funct3) {
    is(0.U) { aluRes := Mux(isOp && arith, rs1Val - aluB, rs1Val + aluB) }             // add/sub
    is(1.U) { aluRes := (rs1Val << shamt)(31, 0) }                                     // sll
    is(2.U) { aluRes := (rs1Val.asSInt < aluB.asSInt).asUInt }                         // slt
    is(3.U) { aluRes := (rs1Val < aluB).asUInt }                                       // sltu
    is(4.U) { aluRes := rs1Val ^ aluB }                                                // xor
    is(5.U) { aluRes := Mux(arith, (rs1Val.asSInt >> shamt).asUInt, rs1Val >> shamt) } // srl/sra
    is(6.U) { aluRes := rs1Val | aluB }                                                // or
    is(7.U) { aluRes := rs1Val & aluB }                                                // and
  }

  // ---------- Branch Condition ----------
  val eq  = rs1Val === rs2Val
  val lt  = rs1Val.asSInt < rs2Val.asSInt
  val ltu = rs1Val < rs2Val

  val taken = MuxLookup(funct3, false.B)(Seq(
    0.U -> eq,   1.U -> !eq,    // beq, bne
    4.U -> lt,   5.U -> !lt,    // blt, bge
    6.U -> ltu,  7.U -> !ltu    // bltu, bgeu
  ))

  // ---------- Load/Store Byte Lanes (aligned accesses only) ----------
  val byteOff  = aluOut(1, 0)

  val baseMask = MuxLookup(funct3(1, 0), "b1111".U(4.W))(Seq(
    0.U -> "b0001".U,  // Byte
    1.U -> "b0011".U   // Half
  ))

  val storeMask = (baseMask << byteOff)(3, 0)
  val storeData = (rs2Val << (byteOff ## 0.U(3.W)))(31, 0) // Move data to its byte lane

  val shifted = bridge.io.resp.bits >> (byteOff ## 0.U(3.W)) // Move the loaded lane down

  val loadVal = MuxLookup(funct3, shifted)(Seq(
    0.U -> Cat(Fill(24, shifted(7)),  shifted(7, 0)),   // lb
    1.U -> Cat(Fill(16, shifted(15)), shifted(15, 0)),  // lh
    4.U -> shifted(7, 0),                               // lbu
    5.U -> shifted(15, 0)                               // lhu
  ))

  //////////////////////////////////
  //
  //  FSM
  //
  //////////////////////////////////
  switch(stateReg) {
    is (writeBack) {
      // Commit the result to rd (never x0)
      when(writesRd && rd =/= 0.U) {
        registers(rd - 1.U) := Mux(isLoad, loadData, aluOut)
      }

      programCounter := Mux(takeJump, jumpTarget, programCounter + 4.U)
      stateReg := instructionFetch
    }

    is (instructionFetch) {
      // Request instruction from memory
      when(!reqSent) {
        bridge.io.req.valid := true.B
        bridge.io.req.bits.addr := programCounter
        when(bridge.io.req.fire) { reqSent := true.B }
      }

      // Capture fetched instruction
      when(bridge.io.resp.valid) {
        operation := bridge.io.resp.bits
        reqSent := false.B
        stateReg := instructionDecode
      }
    }

    is (instructionDecode) {
      realOp := isReal // fields and immediates are decoded combinationally above
      stateReg := execute
    } 

    is (execute) {
      // Result: ALU value, effective address, or link address
      aluOut := MuxCase(aluRes, Seq(
        isLui              -> immU,
        isAuipc            -> (programCounter + immU),
        (isJal || isJalr)  -> (programCounter + 4.U),
        isLoad             -> (rs1Val + immI),
        isStore            -> (rs1Val + immS)
      ))

      // Jump target (independent of the branch condition) and whether to take it
      jumpTarget := MuxCase(programCounter + immB, Seq(
        isJal  -> (programCounter + immJ),
        isJalr -> ((rs1Val + immI) & ~1.U(32.W))
      ))
      takeJump := isJal || isJalr || (isBranch && taken)
      stateReg := Mux(isEcall, dump, memoryAccess)
    }

    is (memoryAccess) {
      when(isLoad || isStore) {
        // Send memory request
        when(!reqSent) {
          bridge.io.req.valid      := true.B
          bridge.io.req.bits.write := isStore
          bridge.io.req.bits.addr  := aluOut
          bridge.io.req.bits.mask  := Mux(isStore, storeMask, 0.U)
          bridge.io.req.bits.data  := storeData
          when(bridge.io.req.fire) { reqSent := true.B }
        }

        // Wait for memory response
        when(bridge.io.resp.valid) { // read data, or write acknowledge
          loadData := loadVal
          reqSent  := false.B
          stateReg := writeBack
        }
      }.otherwise {
        stateReg := writeBack // no memory access needed
      }
    }

    is (dump) {
      // Write x1..x31 to PC memory at 0x8100 + 4*n
      when(!reqSent) {
        bridge.io.req.valid      := true.B
        bridge.io.req.bits.write := true.B
        bridge.io.req.bits.addr  := "h8100".U + (dumpIdx ## 0.U(2.W))
        bridge.io.req.bits.mask  := "b1111".U
        bridge.io.req.bits.data  := registers(dumpIdx)
        when(bridge.io.req.fire) { reqSent := true.B }
      }
      when(bridge.io.resp.valid) {
        reqSent := false.B
        when(dumpIdx === 31.U) {
          stateReg := halt
        }.otherwise {
          dumpIdx := dumpIdx + 1.U
        }
      }
    }

    is (halt) { } // stay here forever
  }
}

//////////////////////////////////
//
//  GENERATE VERILOG
//
//////////////////////////////////
object Main extends App {
  ChiselStage.emitSystemVerilogFile(
    new riscv(),
    args = Array("--target-dir", "."),
    firtoolOpts = Array("--disable-layers=Verification")
  )
}
