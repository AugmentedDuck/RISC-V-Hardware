set_param general.maxThreads 12

set verilog_files [glob -nocomplain *.sv]

read_verilog $verilog_files

read_xdc GameBasys3.xdc

synth_design -top riscv -part xc7a35tcpg236-1

opt_design
place_design
route_design

write_bitstream -force riscv.bit

exit