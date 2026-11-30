import chisel3._
import chisel3.util._

class MemReq extends Bundle {
  val write = Bool()
  val addr  = UInt(32.W)
  val mask  = UInt(4.W)
  val data  = UInt(32.W)
}

class MemBridge(div: Int) extends Module {
  val io = IO(new Bundle {
    val rx      = Input(Bool())
    
    val tx      = Output(Bool())
    val started = Output(Bool())
    
    val req     = Flipped(Decoupled(new MemReq))
    
    val resp    = Valid(UInt(32.W))
  })

  //////////////////////////////////
  //
  //  MODULES
  //
  //////////////////////////////////
  val uTx = Module(new UartTx(div))
  val uRx = Module(new UartRx(div))

  //////////////////////////////////
  //
  //  CONNECT MODULES
  //
  //////////////////////////////////
  io.tx     := uTx.io.tx
  
  uRx.io.rx := io.rx

  //////////////////////////////////
  //
  //  FSM INIT
  //
  //////////////////////////////////
  val sWaitStart :: sIdle :: sSend :: sRecv :: Nil = Enum(4)
  val state = RegInit(sWaitStart)

  //////////////////////////////////
  //
  //  REGISTERS
  //
  //////////////////////////////////
  val txBuf   = Reg(Vec(10, UInt(8.W)))
  val txLen   = RegInit(0.U(4.W))

  val idx     = RegInit(0.U(4.W))

  val rxBuf   = Reg(Vec(4, UInt(8.W)))
  val rxLeft  = RegInit(0.U(3.W))

  val isWrite = RegInit(false.B)
  val done    = WireDefault(false.B)

  //////////////////////////////////
  //
  //  CONNECT REGISTERS
  //
  //////////////////////////////////
  io.started    := state =/= sWaitStart
  io.req.ready  := state === sIdle
  io.resp.valid := RegNext(done, false.B)
  io.resp.bits  := Cat(rxBuf.reverse)

  uTx.io.in.valid := state === sSend
  uTx.io.in.bits  := txBuf(idx)
  uRx.io.out.ready := state === sWaitStart || state === sRecv

  //////////////////////////////////
  //
  //  FSM
  //
  //////////////////////////////////
  switch(state) {
    is(sWaitStart) {
      when(uRx.io.out.fire) { state := sIdle }
    }
    is(sIdle) {
      when(io.req.fire) {
        val r = io.req.bits

        txBuf(0) := r.write.asUInt
        txBuf(5) := r.mask

        for (i <- 0 until 4) {
          txBuf(1 + i) := r.addr(8 * i + 7, 8 * i)
          txBuf(6 + i) := r.data(8 * i + 7, 8 * i)
        }

        txLen   := Mux(r.write, 10.U, 5.U)
        isWrite := r.write
        idx     := 0.U

        state   := sSend
      }
    }
    is(sSend) {
      when(uTx.io.in.fire) {
        idx := idx + 1.U

        when(idx === txLen - 1.U) {
          rxLeft := Mux(isWrite, 1.U, 4.U)

          state  := sRecv
        }
      }
    }
    is(sRecv) {
      when(uRx.io.out.fire) {
        rxBuf  := VecInit(rxBuf.tail :+ uRx.io.out.bits)
        rxLeft := rxLeft - 1.U

        when(rxLeft === 1.U) {
          done  := true.B

          state := sIdle
        }
      }
    }
  }
}