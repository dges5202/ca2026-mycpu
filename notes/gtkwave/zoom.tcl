# Snap view to the full 34÷1 transaction (fire→resp)
catch {gtkwave::setZoomRangeTimes 25480 25560}
catch {gtkwave::setWindowStartTime 25480}
catch {gtkwave::setMarker 25483}
catch {gtkwave::setNamedMarker A 25483 "fire"}
catch {gtkwave::setNamedMarker B 25551 "resp"}
puts "zoom WIN=[gtkwave::getWindowStartTime]..[gtkwave::getWindowEndTime]"
