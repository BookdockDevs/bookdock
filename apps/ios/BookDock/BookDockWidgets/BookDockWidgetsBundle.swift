import SwiftUI
import WidgetKit

@main
struct BookDockWidgetsBundle: WidgetBundle {
    var body: some Widget {
        ContinueReadingWidget()
        ReadingGoalsWidget()
        ReadingStatsWidget()
        ReadingTimerLiveActivity()
    }
}
