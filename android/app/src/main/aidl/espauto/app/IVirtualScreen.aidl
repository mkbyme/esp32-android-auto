package espauto.app;

import android.view.Surface;

/** Chạy trong tiến trình riêng với quyền shell, xem VirtualScreenServer. */
interface IVirtualScreen {
    /** Tạo màn hình ảo vẽ vào surface. client chết thì tự đóng. Trả về displayId. */
    int open(in Surface surface, int width, int height, int dpi, IBinder client);
    /** Mở Google Maps trên màn hình ảo, hoặc kéo nó về đó. Trả về lỗi, null là được. */
    String launchMaps();
    /** Tìm địa điểm trên màn hình ảo; mode null là chỉ tìm, "d" dẫn đường ô tô, "l" xe máy. Trả về lỗi, null là được. */
    String search(String query, String mode);
    /** Đặt chữ vào ô tìm kiếm của Google Maps để nó hiện gợi ý; enter thì tìm luôn. Trả về lỗi, null là được. */
    String typeText(String text, boolean enter);
    /** Chạm trên màn hình ảo: action của MotionEvent, tọa độ theo pixel của màn hình ảo. */
    void touch(int action, float x, float y);
    /** Đóng màn hình ảo, bật lại tấm nền. Tiến trình vẫn chờ phiên sau. */
    void close();
}
