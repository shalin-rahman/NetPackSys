# Records assets/demo.gif. Run from the repository root:  vhs scripts/demo.tape
# Needs VHS (https://github.com/charmbracelet/vhs), a JDK 21+ on PATH, and the built jar:
#   mvn -q package -DskipTests
Output assets/demo.gif
Require java
Set Shell "bash"
Set FontSize 18
Set Width 1200
Set Height 600
Set Padding 20
Set TypingSpeed 40ms

Hide
Type 'cd "$(bash scripts/demo-setup.sh)" && clear'
Enter
Show

Type "# Simulation Mode: no Npcap, admin rights or network needed"
Enter
Type "printf 'sim\n3\nALL\n' | java -jar netpacksys.jar 2>/dev/null | grep -E 'SIMULATION|Capturing|FINAL PACKET'"
Enter
Sleep 8s

Type "# one packet's delay summary, from the log the run just wrote"
Enter
Type "grep -m1 DELAY_SUMMARY packet_analysis_log.txt | tr '\t' '\n' | head -6"
Enter
Sleep 4s
