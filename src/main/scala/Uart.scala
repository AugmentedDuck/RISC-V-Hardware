import chisel3._
import chisel3.util._

//////////////////////////////////
//
//  UART TRANSMITTER
//
//////////////////////////////////
class UartTx(div: Int) extends Module {
  val io = IO(new Bundle {
    val tx = Output(Bool())

    val in = Flipped(Decoupled(UInt(8.W)))
  })

  //////////////////////////////////
  //
  //  REGISTERS
  //
  //////////////////////////////////
  val shift  = RegInit("h3ff".U(10.W))
  val bits   = RegInit(0.U(4.W))
  val clkCnt = RegInit(0.U(log2Ceil(div).W))

  // HANDSAKE
  io.in.ready := bits === 0.U
  io.tx       := shift(0)

  when(io.in.fire) {
    shift  := Cat(1.U(1.W), io.in.bits, 0.U(1.W)) // stop, data, start
    bits   := 10.U
    clkCnt := (div - 1).U
  }.elsewhen(bits =/= 0.U) {
    when(clkCnt === 0.U) {
      shift  := Cat(1.U(1.W), shift(9, 1))
      bits   := bits - 1.U
      clkCnt := (div - 1).U
    }.otherwise {
      clkCnt := clkCnt - 1.U
    }
  }
}

//////////////////////////////////
//
//  UART RECEIVER
//
//////////////////////////////////
class UartRx(div: Int) extends Module {
  val io = IO(new Bundle {
    val rx  = Input(Bool())
    val out = Decoupled(UInt(8.W))
  })

  //////////////////////////////////
  //
  //  REGISTERS
  //
  //////////////////////////////////
  val rxSync = RegNext(RegNext(io.rx, true.B), true.B) // Synchronize asynchronous RX input to the clock domain
  val busy   = RegInit(false.B)
  val bits   = RegInit(0.U(4.W))
  val clkCnt = RegInit(0.U(log2Ceil(div * 2).W))
  val shift  = RegInit(0.U(8.W))
  val valid  = RegInit(false.B)

  // HANDSHAKE
  io.out.valid := valid
  io.out.bits  := shift

  when(io.out.fire) { valid := false.B }

  when(!busy) {
    when(!rxSync) { // start bit
      busy   := true.B
      bits   := 8.U
      clkCnt := (div + div / 2 - 1).U // middle of bit 0
    }
  }.otherwise {
    when(clkCnt =/= 0.U) {
      clkCnt := clkCnt - 1.U
    }.otherwise {
      clkCnt := (div - 1).U
      
      when(bits =/= 0.U) {
        shift := Cat(rxSync, shift(7, 1))
        bits  := bits - 1.U
      }.otherwise { // stop bit
        busy  := false.B
        valid := true.B
      }
    }
  }
}