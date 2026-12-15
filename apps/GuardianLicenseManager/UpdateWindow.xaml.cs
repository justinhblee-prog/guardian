using System.Collections.ObjectModel;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Text.Json;
using System.Text.Json.Serialization;
using System.Windows;

namespace GuardianLicenseManager;

public partial class UpdateWindow : Window
{
    private readonly HttpClient _http = new() { Timeout = TimeSpan.FromSeconds(30) };
    private readonly ObservableCollection<UpdateRow> _rows = [];
    private static readonly JsonSerializerOptions JsonOptions = new() { PropertyNameCaseInsensitive = true };

    public UpdateWindow(Uri baseAddress, string token)
    {
        InitializeComponent();
        _http.BaseAddress = baseAddress;
        _http.DefaultRequestHeaders.Authorization = new AuthenticationHeaderValue("Bearer", token);
        _http.DefaultRequestHeaders.CacheControl = new System.Net.Http.Headers.CacheControlHeaderValue { NoStore = true };
        UpdateGrid.ItemsSource = _rows;
        Loaded += async (_, _) => await LoadUpdates();
    }

    private async Task LoadUpdates()
    {
        try
        {
            using var response = await _http.GetAsync("v1/admin/updates");
            var body = await response.Content.ReadAsStringAsync();
            if (!response.IsSuccessStatusCode)
                throw new InvalidOperationException($"서버 오류 {(int)response.StatusCode}: {body}");
            var result = JsonSerializer.Deserialize<UpdateListResponse>(body, JsonOptions)
                ?? throw new InvalidOperationException("서버 업데이트 응답을 해석할 수 없습니다.");
            _rows.Clear();
            foreach (var update in result.Updates ?? []) _rows.Add(new UpdateRow(update));
            StatusText.Text = $"등록된 업데이트 {_rows.Count:N0}건을 불러왔습니다. 현재 화면은 조회 전용입니다.";
        }
        catch (Exception ex) { StatusText.Text = ex.Message; }
    }

    private async void Refresh_Click(object sender, RoutedEventArgs e) => await LoadUpdates();

    private sealed class UpdateListResponse
    {
        [JsonPropertyName("updates")] public List<UpdateDto>? Updates { get; set; }
    }

    private sealed class UpdateDto
    {
        public string Channel { get; set; } = "";
        public string Track { get; set; } = "";
        [JsonPropertyName("version_code")] public int VersionCode { get; set; }
        [JsonPropertyName("version_name")] public string VersionName { get; set; } = "";
        public string Sha256 { get; set; } = "";
        [JsonPropertyName("size_bytes")] public long SizeBytes { get; set; }
        [JsonPropertyName("min_supported_version_code")] public int MinSupportedVersionCode { get; set; }
        public bool Published { get; set; }
        [JsonPropertyName("published_at")] public DateTimeOffset? PublishedAt { get; set; }
        [JsonPropertyName("public_to_users")] public bool PublicToUsers { get; set; }
    }

    private sealed class UpdateRow(UpdateDto x)
    {
        public string ChannelLabel => x.Channel;
        public string TrackLabel => x.Track;
        public string Version => $"{x.VersionName} ({x.VersionCode})";
        public string MinVersionLabel => x.MinSupportedVersionCode.ToString();
        public string SizeLabel => x.SizeBytes.ToString("N0") + " bytes";
        public string PublishedLabel => x.PublishedAt?.ToLocalTime().ToString("yyyy-MM-dd HH:mm") ?? "—";
        public string VisibilityLabel => x.PublicToUsers ? "공개" : "비공개";
        public string StatusLabel => x.Published ? "게시됨" : "미게시";
    }
}
