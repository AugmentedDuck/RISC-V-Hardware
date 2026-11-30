import chisel3._
import chisel3.util._
// import circt.stage.ChiselStage
import _root_.circt.stage.ChiselStage

class riscv() extends Module {
  val io = IO(new Bundle {
    val rx = Input(Bool())

    val tx = Output(Bool())
    val realOperation = Output(Bool())
  })

  val writeBack :: instructionFetch :: instructionDecode :: execute :: memoryAccess :: Nil = Enum(5)
  val stateReg = RegInit(instructionFetch)

  val bridge = Module(new MemBridge(868)) // 100 MHz / 115200 baud
  val operation = RegInit(0.U(32.W))
  val programCounter = RegInit(0.U(10.W))
  val fetchSent = RegInit(false.B)

  val registers = RegInit(VecInit(Seq.fill(32)(0.U(32.W))))

  io.tx := bridge.io.tx
  bridge.io.rx := io.rx
  bridge.io.req.valid := false.B
  bridge.io.req.bits := 0.U.asTypeOf(new MemReq)

  io.realOperation := false.B

  switch(stateReg) {
    is (writeBack) {
      stateReg := instructionFetch
    }
    is (instructionFetch) {
      when(!fetchSent) {
        bridge.io.req.valid := true.B
        bridge.io.req.bits.addr := programCounter
        when(bridge.io.req.fire) { fetchSent := true.B }
      }
      when(bridge.io.resp.valid) {
        operation := bridge.io.resp.bits
        fetchSent := false.B
        stateReg := instructionDecode
      }
    }
    is (instructionDecode) {
      val rs1_loc = operation(19,15)
      val rs2_loc = operation(24,20)
      val rd_loc  = operation(11,7) 
      val funct3  = operation(31,25)
      val funct7  = operation(14,12)

      val opcode = operation(6,0)

      when(opcode === "b110011".U) {
        // R
        io.realOperation := true.B
      }.elsewhen (opcode === "b0010011".U) {
        // I1
        io.realOperation := true.B
      }.elsewhen (opcode === "b0000011".U) {
        // I2
        io.realOperation := true.B
      }.elsewhen (opcode === "b1100111".U) {
        // I3
        io.realOperation := true.B
      }.elsewhen (opcode === "b1110011".U) {
        // I4
        io.realOperation := true.B
      }.elsewhen (opcode === "b0100011".U) {
        // S
        io.realOperation := true.B
      }.elsewhen (opcode === "b1100011".U) {
        // B
        io.realOperation := true.B
      }.elsewhen (opcode === "b1101111".U) {
        // J
        io.realOperation := true.B
      }.elsewhen (opcode === "b0110111".U) {
        // U1
        io.realOperation := true.B
      }.elsewhen (opcode === "b0010111".U) {
        // U2
        io.realOperation := true.B
      }.otherwise {
        io.realOperation := false.B
      }
      stateReg := execute
    } 
    is (execute) {
      stateReg := memoryAccess
    }
    is (memoryAccess) {
      stateReg := writeBack
    }
  }

  val imm = 0.U(25.W)

}

// generate Verilog
object Main extends App {
  ChiselStage.emitSystemVerilogFile(
    new riscv(),
    args = Array("--target-dir", "."),
    firtoolOpts = Array("--disable-layers=Verification")
  )
}
