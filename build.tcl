set_param general.maxThreads 24

set verilog_files [glob -nocomplain *.sv]

read_verilog $verilog_files

read_xdc GameBasys3.xdc

synth_design -top riscv -part xc7a35tcpg236-1

opt_design
place_design
phys_opt_design
route_design

report_timing_summary -file timing.rpt
report_timing -max_paths 5 -file timing_paths.rpt

write_bitstream -force riscv.bit

exit